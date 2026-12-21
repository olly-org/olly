package io.github.olly_org.olly.room.ws;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.identity.TenantScope;
import io.github.olly_org.olly.identity.VerifiedWsTicket;
import io.github.olly_org.olly.identity.WsTicketService;
import io.github.olly_org.olly.realtime.pubsub.PubSub;
import io.github.olly_org.olly.room.InvalidRoomTokenException;
import io.github.olly_org.olly.room.RoomInputException;
import io.github.olly_org.olly.room.RoomNotFoundException;
import io.github.olly_org.olly.room.RoomService;
import io.github.olly_org.olly.room.RoomUpdate;
import io.github.olly_org.olly.room.RoomViewSnapshot;
import io.github.olly_org.olly.room.Viewer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Raw WebSocket gateway for rooms at {@code /ws/rooms/{roomId}}. Clients authenticate with a first
 * {@code hello} frame rather than query parameters, receive viewer-specific snapshots over a
 * bounded per-connection send queue, and get a {@code reconnect} hint on queue overflow or server
 * shutdown.
 */
@ConditionalOnRole(Role.GATEWAY)
@Component
class RoomWebSocketHandler extends TextWebSocketHandler implements SmartLifecycle {
  private static final Logger logger = LoggerFactory.getLogger(RoomWebSocketHandler.class);

  static final int DEFAULT_QUEUE_CAPACITY = 32;
  static final CloseStatus UNAUTHORIZED = new CloseStatus(4401, "Unauthorized");
  static final CloseStatus NOT_FOUND = new CloseStatus(4404, "Room not found");
  static final CloseStatus SLOW_CONSUMER =
      new CloseStatus(4408, "Slow consumer; reconnect with resume token");
  private static final String PREFIX = "/ws/rooms/";
  private static final OutboundFrame POISON = new OutboundFrame(null, null);

  private final RoomService rooms;
  private final PubSub pubSub;
  private final WsTicketService wsTickets;
  private final boolean anonymousAllowed;
  private final JsonMapper json;
  private final int queueCapacity;
  private final Map<String, Connection> connections = new ConcurrentHashMap<>();
  private final Counter disconnectedSlowConsumer;
  private final Counter disconnectedShutdown;
  private final Counter disconnectedUnauthorized;
  private final Counter disconnectedNotFound;
  private final Counter disconnectedQueryToken;
  private volatile boolean running;

  @org.springframework.beans.factory.annotation.Autowired
  RoomWebSocketHandler(
      RoomService rooms,
      PubSub pubSub,
      WsTicketService wsTickets,
      OllyProperties olly,
      JsonMapper json,
      MeterRegistry meters) {
    this(
        rooms,
        pubSub,
        wsTickets,
        olly.auth().anonymous().enabled(),
        json,
        meters,
        DEFAULT_QUEUE_CAPACITY);
  }

  RoomWebSocketHandler(RoomService rooms, PubSub pubSub, JsonMapper json, MeterRegistry meters) {
    this(rooms, pubSub, null, true, json, meters, DEFAULT_QUEUE_CAPACITY);
  }

  RoomWebSocketHandler(
      RoomService rooms, PubSub pubSub, JsonMapper json, MeterRegistry meters, int queueCapacity) {
    this(rooms, pubSub, null, true, json, meters, queueCapacity);
  }

  private RoomWebSocketHandler(
      RoomService rooms,
      PubSub pubSub,
      WsTicketService wsTickets,
      boolean anonymousAllowed,
      JsonMapper json,
      MeterRegistry meters,
      int queueCapacity) {
    this.rooms = rooms;
    this.pubSub = pubSub;
    this.wsTickets = wsTickets;
    this.anonymousAllowed = anonymousAllowed;
    this.json = json;
    this.queueCapacity = queueCapacity;
    Gauge.builder("olly.rooms.ws.connections", connections, Map::size)
        .description("Open room WebSocket connections")
        .register(meters);
    this.disconnectedSlowConsumer = disconnectedCounter(meters, "slow_consumer");
    this.disconnectedShutdown = disconnectedCounter(meters, "server_shutdown");
    this.disconnectedUnauthorized = disconnectedCounter(meters, "unauthorized");
    this.disconnectedNotFound = disconnectedCounter(meters, "not_found");
    this.disconnectedQueryToken = disconnectedCounter(meters, "query_token");
  }

  private static Counter disconnectedCounter(MeterRegistry meters, String reason) {
    return Counter.builder("olly.rooms.ws.disconnected")
        .description("Room WebSocket connections closed by the gateway")
        .tag("reason", reason)
        .register(meters);
  }

  @Override
  public void afterConnectionEstablished(WebSocketSession session) throws Exception {
    if (!running) {
      session.close(CloseStatus.GOING_AWAY);
      return;
    }
    URI uri = session.getUri();
    if (uri != null
        && uri.getRawQuery() != null
        && (uri.getRawQuery().contains("token") || uri.getRawQuery().contains("ticket"))) {
      disconnectedQueryToken.increment();
      session.close(
          CloseStatus.POLICY_VIOLATION.withReason(
              "Send the room token or WebSocket ticket in the hello frame, not the query string."));
      return;
    }
    UUID roomId = extractRoomId(uri);
    if (roomId == null) {
      session.close(CloseStatus.POLICY_VIOLATION.withReason("Invalid room id."));
      return;
    }
    Connection connection = new Connection(session, roomId, queueCapacity);
    connections.put(session.getId(), connection);
    connection.startDrain();
  }

  @Override
  protected void handleTextMessage(WebSocketSession session, TextMessage message) {
    Connection connection = connections.get(session.getId());
    if (connection == null || connection.isClosed()) {
      return;
    }
    JsonNode frame;
    try {
      frame = json.readTree(message.getPayload());
    } catch (RuntimeException e) {
      connection.enqueue(errorFrame(null, "BAD_REQUEST", "Message must be valid JSON."));
      return;
    }
    if (!frame.isObject() || !frame.hasNonNull("type") || !frame.get("type").isString()) {
      connection.enqueue(errorFrame(null, "BAD_REQUEST", "Message must have a string type."));
      return;
    }
    String type = frame.get("type").stringValue();

    if (!connection.isAuthenticated()) {
      if (!"hello".equals(type)) {
        disconnectedUnauthorized.increment();
        connection.closeWithFrame(
            errorFrame(null, "UNAUTHORIZED", "First message must be hello."), UNAUTHORIZED);
        return;
      }
      handleHello(connection, frame);
      return;
    }

    switch (type) {
      case "ping" -> connection.enqueue(pongFrame());
      case "input" -> handleInput(connection, frame);
      default ->
          connection.enqueue(
              errorFrame(null, "BAD_REQUEST", "Unknown message type '" + type + "'."));
    }
  }

  @Override
  public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
    Connection connection = connections.remove(session.getId());
    if (connection != null) {
      connection.cleanup();
    }
  }

  @Override
  public void handleTransportError(WebSocketSession session, Throwable exception) {
    Connection connection = connections.remove(session.getId());
    if (connection != null) {
      connection.cleanup();
    }
    logger.debug("WebSocket transport error for session {}", session.getId(), exception);
  }

  @Override
  public synchronized void start() {
    running = true;
  }

  @Override
  public synchronized void stop() {
    running = false;
    for (Connection connection : connections.values()) {
      disconnectedShutdown.increment();
      connection.disconnectWithReconnectHint("server_shutdown", CloseStatus.GOING_AWAY);
    }
    connections.clear();
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  int activeConnections() {
    return connections.size();
  }

  private void handleHello(Connection connection, JsonNode frame) {
    String ticket = readString(frame, "ticket");
    String frameToken = readString(frame, "token");

    UUID tenantId;
    String effectiveToken;
    if (ticket != null) {
      if (wsTickets == null) {
        disconnectedUnauthorized.increment();
        connection.closeWithFrame(
            errorFrame(null, "UNAUTHORIZED", "Invalid or expired WebSocket ticket."), UNAUTHORIZED);
        return;
      }
      Optional<VerifiedWsTicket> verified = wsTickets.consume(ticket, connection.roomId);
      if (verified.isEmpty()) {
        disconnectedUnauthorized.increment();
        connection.closeWithFrame(
            errorFrame(null, "UNAUTHORIZED", "Invalid or expired WebSocket ticket."), UNAUTHORIZED);
        return;
      }
      tenantId = verified.get().tenantId();
      effectiveToken = verified.get().roomToken() != null ? verified.get().roomToken() : frameToken;
    } else {
      if (!anonymousAllowed) {
        disconnectedUnauthorized.increment();
        connection.closeWithFrame(
            errorFrame(
                null,
                "UNAUTHORIZED",
                "WebSocket ticket is required when anonymous access is disabled."),
            UNAUTHORIZED);
        return;
      }
      tenantId = TenantContext.DEFAULT_TENANT_ID;
      effectiveToken = frameToken;
    }

    if (effectiveToken == null) {
      disconnectedUnauthorized.increment();
      connection.closeWithFrame(
          errorFrame(null, "UNAUTHORIZED", "Room token must not be blank."), UNAUTHORIZED);
      return;
    }

    Viewer viewer;
    try (TenantScope.Handle _ = TenantScope.bind(tenantId)) {
      viewer = rooms.authenticate(connection.roomId, effectiveToken);
    } catch (RoomNotFoundException e) {
      disconnectedNotFound.increment();
      connection.closeWithFrame(errorFrame(null, "NOT_FOUND", e.getMessage()), NOT_FOUND);
      return;
    } catch (InvalidRoomTokenException e) {
      disconnectedUnauthorized.increment();
      connection.closeWithFrame(errorFrame(null, "UNAUTHORIZED", e.getMessage()), UNAUTHORIZED);
      return;
    }

    // Subscribe before reading the initial view so updates in between aren't missed.
    PubSub.Subscription subscription =
        pubSub.subscribe(
            RoomUpdate.channel(connection.roomId), payload -> onRoomUpdate(connection, payload));
    connection.authenticate(viewer, effectiveToken, tenantId, subscription);

    connection.enqueue(welcomeFrame(connection.roomId, viewer));
    rooms
        .viewFor(connection.roomId, viewer)
        .ifPresent(snapshot -> sendIfNewer(connection, snapshot));
  }

  private static String readString(JsonNode frame, String field) {
    JsonNode node = frame.get(field);
    if (node == null || !node.isString() || node.stringValue().isBlank()) {
      return null;
    }
    return node.stringValue().strip();
  }

  private void handleInput(Connection connection, JsonNode frame) {
    UUID inputId;
    try {
      JsonNode idNode = frame.get("inputId");
      if (idNode == null || !idNode.isString()) {
        connection.enqueue(errorFrame(null, "BAD_REQUEST", "inputId must be a UUID."));
        return;
      }
      inputId = UUID.fromString(idNode.stringValue());
    } catch (IllegalArgumentException e) {
      connection.enqueue(errorFrame(null, "BAD_REQUEST", "inputId must be a valid UUID."));
      return;
    }

    JsonNode kindNode = frame.get("kind");
    if (kindNode == null || !kindNode.isString() || kindNode.stringValue().isBlank()) {
      connection.enqueue(errorFrame(inputId, "BAD_REQUEST", "kind must not be blank."));
      return;
    }
    String kind = kindNode.stringValue().strip();
    JsonNode payload = frame.get("payload");

    try (TenantScope.Handle _ = TenantScope.bind(connection.tenantId)) {
      RoomViewSnapshot updated =
          rooms.submitInput(connection.roomId, connection.token, inputId, kind, payload);
      connection.enqueue(ackFrame(inputId, updated.version()));
      sendIfNewer(connection, updated);
    } catch (RoomInputException | IllegalArgumentException e) {
      connection.enqueue(errorFrame(inputId, "BAD_REQUEST", e.getMessage()));
    } catch (InvalidRoomTokenException e) {
      connection.closeWithFrame(errorFrame(inputId, "UNAUTHORIZED", e.getMessage()), UNAUTHORIZED);
    } catch (RoomNotFoundException e) {
      connection.closeWithFrame(errorFrame(inputId, "NOT_FOUND", e.getMessage()), NOT_FOUND);
    }
  }

  private void onRoomUpdate(Connection connection, byte[] payload) {
    if (connection.isClosed() || !connection.isAuthenticated()) {
      return;
    }
    RoomUpdate update = json.readValue(payload, RoomUpdate.class);
    if (update.version() <= connection.lastSentVersion.get()) {
      return;
    }
    rooms
        .viewFor(connection.roomId, connection.viewer)
        .ifPresent(snapshot -> sendIfNewer(connection, snapshot));
  }

  private void sendIfNewer(Connection connection, RoomViewSnapshot snapshot) {
    if (connection.markSentIfNewer(snapshot.version())) {
      connection.enqueue(viewFrame(snapshot));
    }
  }

  private String welcomeFrame(UUID roomId, Viewer viewer) {
    ObjectNode node = json.createObjectNode();
    node.put("type", "welcome");
    node.put("roomId", roomId.toString());
    switch (viewer) {
      case Viewer.Host _ -> node.put("role", "HOST");
      case Viewer.Player player -> {
        node.put("role", "PLAYER");
        node.put("participantId", player.participantId().toString());
      }
    }
    return json.writeValueAsString(node);
  }

  private String viewFrame(RoomViewSnapshot snapshot) {
    ObjectNode node = json.createObjectNode();
    node.put("type", "view");
    node.put("roomId", snapshot.roomId().toString());
    node.put("version", snapshot.version());
    if (snapshot.nextDeadline() != null) {
      node.put("nextDeadline", snapshot.nextDeadline().toString());
    } else {
      node.putNull("nextDeadline");
    }
    node.set("view", snapshot.view());
    return json.writeValueAsString(node);
  }

  private String ackFrame(UUID inputId, long version) {
    ObjectNode node = json.createObjectNode();
    node.put("type", "ack");
    node.put("inputId", inputId.toString());
    node.put("version", version);
    return json.writeValueAsString(node);
  }

  private String pongFrame() {
    return "{\"type\":\"pong\"}";
  }

  private String reconnectFrame(String reason) {
    ObjectNode node = json.createObjectNode();
    node.put("type", "reconnect");
    node.put("reason", reason);
    return json.writeValueAsString(node);
  }

  private String errorFrame(UUID inputId, String code, String message) {
    ObjectNode node = json.createObjectNode();
    node.put("type", "error");
    if (inputId != null) {
      node.put("inputId", inputId.toString());
    }
    node.put("code", code);
    node.put("message", message);
    return json.writeValueAsString(node);
  }

  private static UUID extractRoomId(URI uri) {
    if (uri == null || uri.getPath() == null) {
      return null;
    }
    String path = uri.getPath();
    int index = path.indexOf(PREFIX);
    if (index < 0) {
      return null;
    }
    String rest = path.substring(index + PREFIX.length());
    if (rest.isEmpty() || rest.contains("/")) {
      return null;
    }
    try {
      return UUID.fromString(rest);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private record OutboundFrame(String text, CloseStatus closeAfter) {}

  private final class Connection {
    private final WebSocketSession session;
    private final UUID roomId;
    private final BlockingQueue<OutboundFrame> outbound;
    private final AtomicLong lastSentVersion = new AtomicLong(0);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile Viewer viewer;
    private volatile String token;
    private volatile UUID tenantId;
    private volatile PubSub.Subscription subscription;
    private volatile Thread drainThread;

    Connection(WebSocketSession session, UUID roomId, int queueCapacity) {
      this.session = session;
      this.roomId = roomId;
      this.outbound = new ArrayBlockingQueue<>(queueCapacity);
    }

    void startDrain() {
      drainThread = Thread.ofVirtual().name("room-ws-" + session.getId()).start(this::drainLoop);
    }

    void authenticate(
        Viewer viewer, String token, UUID tenantId, PubSub.Subscription subscription) {
      this.viewer = viewer;
      this.token = token;
      this.tenantId = tenantId;
      this.subscription = subscription;
      if (closed.get()) {
        subscription.close();
      }
    }

    boolean isAuthenticated() {
      return viewer != null;
    }

    boolean isClosed() {
      return closed.get();
    }

    boolean markSentIfNewer(long version) {
      while (true) {
        long current = lastSentVersion.get();
        if (version <= current) {
          return false;
        }
        if (lastSentVersion.compareAndSet(current, version)) {
          return true;
        }
      }
    }

    void enqueue(String text) {
      if (closed.get()) {
        return;
      }
      if (!outbound.offer(new OutboundFrame(text, null))) {
        disconnectedSlowConsumer.increment();
        disconnectWithReconnectHint("slow_consumer", SLOW_CONSUMER);
      }
    }

    void closeWithFrame(String text, CloseStatus status) {
      if (!closed.compareAndSet(false, true)) {
        return;
      }
      closeSubscription();
      outbound.clear();
      outbound.offer(new OutboundFrame(text, status));
    }

    void disconnectWithReconnectHint(String reason, CloseStatus status) {
      closeWithFrame(reconnectFrame(reason), status);
    }

    void cleanup() {
      closed.set(true);
      closeSubscription();
      outbound.clear();
      outbound.offer(POISON);
      Thread thread = drainThread;
      if (thread != null && thread != Thread.currentThread()) {
        thread.interrupt();
      }
    }

    private void closeSubscription() {
      PubSub.Subscription sub = subscription;
      subscription = null;
      if (sub != null) {
        sub.close();
      }
    }

    private void drainLoop() {
      try {
        while (true) {
          OutboundFrame frame = outbound.take();
          if (frame == POISON) {
            break;
          }
          if (frame.text() != null && session.isOpen()) {
            session.sendMessage(new TextMessage(frame.text()));
          }
          if (frame.closeAfter() != null) {
            closeSessionQuietly(frame.closeAfter());
            break;
          }
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } catch (IOException | RuntimeException e) {
        logger.debug("Closing room WebSocket {} after write failure", session.getId(), e);
        closeSessionQuietly(CloseStatus.SERVER_ERROR);
      } finally {
        connections.remove(session.getId());
        closeSubscription();
      }
    }

    private void closeSessionQuietly(CloseStatus status) {
      try {
        if (session.isOpen()) {
          session.close(status);
        }
      } catch (IOException | RuntimeException ignored) {
        // Connection already closed.
      }
    }
  }
}
