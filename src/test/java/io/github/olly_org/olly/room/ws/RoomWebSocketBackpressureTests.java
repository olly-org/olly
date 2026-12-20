package io.github.olly_org.olly.room.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.olly_org.olly.realtime.pubsub.PubSub;
import io.github.olly_org.olly.room.RoomService;
import io.github.olly_org.olly.room.RoomViewSnapshot;
import io.github.olly_org.olly.room.Viewer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketExtension;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

class RoomWebSocketBackpressureTests {
  private final JsonMapper json = JsonMapper.builder().build();

  @Test
  void disconnectsSlowConsumerWithReconnectHintWhenQueueOverflows() throws Exception {
    UUID roomId = UUID.randomUUID();
    RoomService rooms = mock(RoomService.class);
    when(rooms.authenticate(roomId, "host-tok")).thenReturn(Viewer.host());
    when(rooms.viewFor(roomId, Viewer.host()))
        .thenReturn(
            Optional.of(
                new RoomViewSnapshot(roomId, 1, null, JsonNodeFactory.instance.objectNode())));

    PubSub noopPubSub =
        new PubSub() {
          @Override
          public void publish(String channel, byte[] payload) {}

          @Override
          public Subscription subscribe(String channel, Consumer<byte[]> listener) {
            return () -> {};
          }
        };

    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    RoomWebSocketHandler handler = new RoomWebSocketHandler(rooms, noopPubSub, json, meters, 2);
    handler.start();

    CountDownLatch releaseFirstSend = new CountDownLatch(1);
    CountDownLatch firstSendStarted = new CountDownLatch(1);
    RecordingSession session =
        new RecordingSession("s1", roomId, firstSendStarted, releaseFirstSend);

    handler.afterConnectionEstablished(session);
    assertThat(meters.get("olly.rooms.ws.connections").gauge().value()).isEqualTo(1.0);
    handler.handleTextMessage(
        session, new TextMessage("{\"type\":\"hello\",\"token\":\"host-tok\"}"));
    assertThat(firstSendStarted.await(5, TimeUnit.SECONDS)).isTrue();

    // Queue capacity is 2; flood ping replies while drain thread is blocked on first send.
    for (int i = 0; i < 6; i++) {
      handler.handleTextMessage(session, new TextMessage("{\"type\":\"ping\"}"));
    }
    releaseFirstSend.countDown();

    await()
        .untilAsserted(() ->
            assertThat(session.closeStatus.get()).isEqualTo(RoomWebSocketHandler.SLOW_CONSUMER));
    assertThat(session.sent)
        .anySatisfy(frame ->
            assertThat(frame)
                .contains("\"type\":\"reconnect\"")
                .contains("\"reason\":\"slow_consumer\""));
    assertThat(
            meters
                .get("olly.rooms.ws.disconnected")
                .tag("reason", "slow_consumer")
                .counter()
                .count())
        .isEqualTo(1.0);
    await()
        .untilAsserted(() ->
            assertThat(meters.get("olly.rooms.ws.connections").gauge().value()).isEqualTo(0.0));
  }

  @Test
  void sendsServerShutdownReconnectHintOnStop() throws Exception {
    UUID roomId = UUID.randomUUID();
    RoomService rooms = mock(RoomService.class);
    when(rooms.authenticate(roomId, "host-tok")).thenReturn(Viewer.host());
    when(rooms.viewFor(roomId, Viewer.host()))
        .thenReturn(
            Optional.of(
                new RoomViewSnapshot(roomId, 1, null, JsonNodeFactory.instance.objectNode())));

    PubSub noopPubSub =
        new PubSub() {
          @Override
          public void publish(String channel, byte[] payload) {}

          @Override
          public Subscription subscribe(String channel, Consumer<byte[]> listener) {
            return () -> {};
          }
        };

    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    RoomWebSocketHandler handler = new RoomWebSocketHandler(rooms, noopPubSub, json, meters);
    handler.start();
    RecordingSession session = new RecordingSession("s2", roomId, null, null);
    handler.afterConnectionEstablished(session);
    handler.handleTextMessage(
        session, new TextMessage("{\"type\":\"hello\",\"token\":\"host-tok\"}"));
    await().untilAsserted(() -> assertThat(session.sent).hasSize(2));

    handler.stop();

    await()
        .untilAsserted(
            () -> assertThat(session.closeStatus.get()).isEqualTo(CloseStatus.GOING_AWAY));
    assertThat(session.sent.getLast())
        .contains("\"type\":\"reconnect\"")
        .contains("\"reason\":\"server_shutdown\"");
    assertThat(
            meters
                .get("olly.rooms.ws.disconnected")
                .tag("reason", "server_shutdown")
                .counter()
                .count())
        .isEqualTo(1.0);
  }

  private static final class RecordingSession implements WebSocketSession {
    private final String id;
    private final URI uri;
    private final CountDownLatch firstSendStarted;
    private final CountDownLatch releaseFirstSend;
    private final AtomicBoolean blockedOnce = new AtomicBoolean();
    private final AtomicBoolean open = new AtomicBoolean(true);
    final List<String> sent = new CopyOnWriteArrayList<>();
    final AtomicReference<CloseStatus> closeStatus = new AtomicReference<>();

    RecordingSession(
        String id, UUID roomId, CountDownLatch firstSendStarted, CountDownLatch releaseFirstSend) {
      this.id = id;
      this.uri = URI.create("ws://localhost:8080/ws/rooms/" + roomId);
      this.firstSendStarted = firstSendStarted;
      this.releaseFirstSend = releaseFirstSend;
    }

    @Override
    public String getId() {
      return id;
    }

    @Override
    public URI getUri() {
      return uri;
    }

    @Override
    public HttpHeaders getHandshakeHeaders() {
      return HttpHeaders.EMPTY;
    }

    @Override
    public Map<String, Object> getAttributes() {
      return Map.of();
    }

    @Override
    public Principal getPrincipal() {
      return null;
    }

    @Override
    public InetSocketAddress getLocalAddress() {
      return null;
    }

    @Override
    public InetSocketAddress getRemoteAddress() {
      return null;
    }

    @Override
    public String getAcceptedProtocol() {
      return null;
    }

    @Override
    public void setTextMessageSizeLimit(int messageSizeLimit) {}

    @Override
    public int getTextMessageSizeLimit() {
      return 65536;
    }

    @Override
    public void setBinaryMessageSizeLimit(int messageSizeLimit) {}

    @Override
    public int getBinaryMessageSizeLimit() {
      return 65536;
    }

    @Override
    public List<WebSocketExtension> getExtensions() {
      return List.of();
    }

    @Override
    public void sendMessage(WebSocketMessage<?> message) throws IOException {
      if (firstSendStarted != null && blockedOnce.compareAndSet(false, true)) {
        firstSendStarted.countDown();
        try {
          releaseFirstSend.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      }
      sent.add(String.valueOf(message.getPayload()));
    }

    @Override
    public boolean isOpen() {
      return open.get();
    }

    @Override
    public void close() {
      close(CloseStatus.NORMAL);
    }

    @Override
    public void close(CloseStatus status) {
      open.set(false);
      closeStatus.compareAndSet(null, status);
    }
  }
}
