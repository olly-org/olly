package io.github.olly_org.olly.room.graphql;

import graphql.GraphQLError;
import graphql.schema.DataFetchingEnvironment;
import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.room.InvalidRoomTokenException;
import io.github.olly_org.olly.room.JoinedRoom;
import io.github.olly_org.olly.room.OpenedRoom;
import io.github.olly_org.olly.room.ResumedRoom;
import io.github.olly_org.olly.room.RoomInputException;
import io.github.olly_org.olly.room.RoomNotFoundException;
import io.github.olly_org.olly.room.RoomService;
import io.github.olly_org.olly.room.RoomStateException;
import io.github.olly_org.olly.room.RoomSummary;
import io.github.olly_org.olly.room.RoomViewSnapshot;
import io.github.olly_org.olly.room.UnknownRoomGameException;
import io.github.olly_org.olly.room.Viewer;
import io.github.olly_org.olly.session.SessionNotFoundException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.GraphQlExceptionHandler;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.stereotype.Controller;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ConditionalOnRole(Role.API)
@Controller
class RoomGraphQlController {
  private final RoomService rooms;
  private final JsonMapper json;

  RoomGraphQlController(RoomService rooms, JsonMapper json) {
    this.rooms = rooms;
    this.json = json;
  }

  @QueryMapping
  RoomPayload room(@Argument UUID id) {
    return rooms.find(id).map(RoomPayload::from).orElse(null);
  }

  @QueryMapping
  RoomPayload roomBySession(@Argument UUID sessionId) {
    return rooms.findBySessionId(sessionId).map(RoomPayload::from).orElse(null);
  }

  @QueryMapping
  RoomViewPayload roomView(@Argument UUID roomId, @Argument String token) {
    return toViewPayload(rooms.view(roomId, token));
  }

  @MutationMapping
  OpenedRoomPayload openRoom(@Argument UUID sessionId) {
    OpenedRoom opened = rooms.openForSession(sessionId);
    return new OpenedRoomPayload(
        opened.roomId(),
        opened.sessionId(),
        opened.joinCode(),
        opened.kind().id(),
        opened.hostToken(),
        opened.version(),
        iso(opened.nextDeadline()),
        toObject(opened.view()));
  }

  @MutationMapping
  JoinedRoomPayload joinRoom(@Argument JoinRoomInput input) {
    JoinedRoom joined = rooms.joinByCode(input.joinCode(), input.displayName());
    return new JoinedRoomPayload(
        joined.roomId(),
        joined.sessionId(),
        joined.participantId(),
        joined.displayName(),
        joined.resumeToken(),
        joined.version(),
        iso(joined.nextDeadline()),
        toObject(joined.view()));
  }

  @MutationMapping
  ResumedRoomPayload resumeRoom(@Argument UUID roomId, @Argument String token) {
    ResumedRoom resumed = rooms.resume(roomId, token);
    String role = resumed.viewer() instanceof Viewer.Host ? "HOST" : "PLAYER";
    return new ResumedRoomPayload(
        resumed.roomId(),
        resumed.sessionId(),
        role,
        resumed.participantId(),
        resumed.displayName(),
        resumed.version(),
        iso(resumed.nextDeadline()),
        toObject(resumed.view()));
  }

  @MutationMapping
  RoomViewPayload sendRoomInput(@Argument SendRoomInput input) {
    JsonNode payload = input.payload() == null ? null : json.valueToTree(input.payload());
    return toViewPayload(
        rooms.submitInput(input.roomId(), input.token(), input.inputId(), input.kind(), payload));
  }

  @GraphQlExceptionHandler({SessionNotFoundException.class, RoomNotFoundException.class})
  GraphQLError notFound(RuntimeException e, DataFetchingEnvironment environment) {
    return error(ErrorType.NOT_FOUND, e.getMessage(), environment);
  }

  @GraphQlExceptionHandler(InvalidRoomTokenException.class)
  GraphQLError unauthorized(InvalidRoomTokenException e, DataFetchingEnvironment environment) {
    return error(ErrorType.UNAUTHORIZED, e.getMessage(), environment);
  }

  @GraphQlExceptionHandler({
    UnknownRoomGameException.class,
    RoomInputException.class,
    RoomStateException.class,
    IllegalArgumentException.class
  })
  GraphQLError badRequest(RuntimeException e, DataFetchingEnvironment environment) {
    return error(ErrorType.BAD_REQUEST, e.getMessage(), environment);
  }

  private RoomViewPayload toViewPayload(RoomViewSnapshot snapshot) {
    return new RoomViewPayload(
        snapshot.roomId(),
        snapshot.version(),
        iso(snapshot.nextDeadline()),
        toObject(snapshot.view()));
  }

  private Object toObject(JsonNode node) {
    return json.readValue(json.writeValueAsString(node), Object.class);
  }

  private static String iso(Instant instant) {
    return instant == null ? null : instant.toString();
  }

  private static GraphQLError error(
      ErrorType type, String message, DataFetchingEnvironment environment) {
    return GraphQLError.newError()
        .errorType(type)
        .message(message)
        .path(environment.getExecutionStepInfo().getPath())
        .location(environment.getField().getSourceLocation())
        .build();
  }

  record JoinRoomInput(String joinCode, String displayName) {}

  record SendRoomInput(UUID roomId, String token, UUID inputId, String kind, Object payload) {}

  record RoomPayload(
      UUID roomId,
      UUID sessionId,
      String kind,
      long version,
      int participantCount,
      String nextDeadline) {
    static RoomPayload from(RoomSummary summary) {
      return new RoomPayload(
          summary.roomId(),
          summary.sessionId(),
          summary.kind().id(),
          summary.version(),
          summary.participantCount(),
          iso(summary.nextDeadline()));
    }
  }

  record OpenedRoomPayload(
      UUID roomId,
      UUID sessionId,
      String joinCode,
      String kind,
      String hostToken,
      long version,
      String nextDeadline,
      Object view) {}

  record JoinedRoomPayload(
      UUID roomId,
      UUID sessionId,
      UUID participantId,
      String displayName,
      String resumeToken,
      long version,
      String nextDeadline,
      Object view) {}

  record ResumedRoomPayload(
      UUID roomId,
      UUID sessionId,
      String role,
      UUID participantId,
      String displayName,
      long version,
      String nextDeadline,
      Object view) {}

  record RoomViewPayload(UUID roomId, long version, String nextDeadline, Object view) {}
}
