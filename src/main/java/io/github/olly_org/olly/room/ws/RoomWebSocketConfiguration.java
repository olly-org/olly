package io.github.olly_org.olly.room.ws;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@ConditionalOnRole(Role.GATEWAY)
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
class RoomWebSocketConfiguration implements WebSocketConfigurer {
  private final RoomWebSocketHandler handler;

  RoomWebSocketConfiguration(RoomWebSocketHandler handler) {
    this.handler = handler;
  }

  @Override
  public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
    registry.addHandler(handler, "/ws/rooms/{roomId}");
  }
}
