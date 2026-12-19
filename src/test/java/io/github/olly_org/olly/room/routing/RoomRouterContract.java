package io.github.olly_org.olly.room.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public abstract class RoomRouterContract {
  private RoomRouter router;

  protected abstract RoomRouter createRoomRouter();

  @BeforeEach
  void setUp() {
    router = createRoomRouter();
  }

  @Test
  void deliversRoutedCommandsInOrderForOneRoom() {
    UUID roomId = UUID.randomUUID();
    List<String> received = new CopyOnWriteArrayList<>();
    router.subscribe((id, bytes) -> {
      if (id.equals(roomId)) {
        received.add(new String(bytes, StandardCharsets.UTF_8));
      }
    });

    List<String> sent = IntStream.range(0, 50).mapToObj(i -> "cmd-" + i).toList();
    sent.forEach(cmd -> router.route(roomId, cmd.getBytes(StandardCharsets.UTF_8)));

    await().untilAsserted(() -> assertThat(received).containsExactlyElementsOf(sent));
  }

  @Test
  void serializesConcurrentCommandsForTheSameRoom() throws Exception {
    UUID roomId = UUID.randomUUID();
    AtomicInteger active = new AtomicInteger();
    AtomicBoolean overlapped = new AtomicBoolean();
    AtomicInteger processed = new AtomicInteger();
    CountDownLatch start = new CountDownLatch(1);

    router.subscribe((id, bytes) -> {
      if (!id.equals(roomId)) {
        return;
      }
      if (active.incrementAndGet() > 1) {
        overlapped.set(true);
      }
      try {
        Thread.sleep(1);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } finally {
        active.decrementAndGet();
        processed.incrementAndGet();
      }
    });

    int total = 60;
    try (ExecutorService pool = Executors.newFixedThreadPool(6)) {
      for (int i = 0; i < total; i++) {
        int n = i;
        pool.submit(() -> {
          try {
            start.await(5, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          router.route(roomId, ("m-" + n).getBytes(StandardCharsets.UTF_8));
        });
      }
      start.countDown();
    }

    await().untilAsserted(() -> assertThat(processed.get()).isEqualTo(total));
    assertThat(overlapped.get()).isFalse();
  }

  @Test
  void stopsDeliveringAfterClose() {
    UUID roomId = UUID.randomUUID();
    List<String> closed = new CopyOnWriteArrayList<>();
    List<String> open = new CopyOnWriteArrayList<>();
    router.subscribe((id, bytes) -> closed.add(new String(bytes, StandardCharsets.UTF_8))).close();
    router.subscribe((id, bytes) -> open.add(new String(bytes, StandardCharsets.UTF_8)));

    router.route(roomId, "ping".getBytes(StandardCharsets.UTF_8));

    await().untilAsserted(() -> assertThat(open).containsExactly("ping"));
    assertThat(closed).isEmpty();
  }

  @Test
  void keepsDeliveringWhenAHandlerFails() {
    UUID roomId = UUID.randomUUID();
    List<String> received = new CopyOnWriteArrayList<>();
    router.subscribe((id, bytes) -> {
      throw new IllegalStateException("handler boom");
    });
    router.subscribe((id, bytes) -> received.add(new String(bytes, StandardCharsets.UTF_8)));

    assertThatNoException()
        .isThrownBy(() -> router.route(roomId, "ok".getBytes(StandardCharsets.UTF_8)));

    await().untilAsserted(() -> assertThat(received).containsExactly("ok"));
  }

  @Test
  void isolatesPayloadBytesAcrossHandlers() {
    UUID roomId = UUID.randomUUID();
    List<String> secondSaw = new CopyOnWriteArrayList<>();
    router.subscribe((id, bytes) -> bytes[0] = 'X');
    router.subscribe((id, bytes) -> secondSaw.add(new String(bytes, StandardCharsets.UTF_8)));

    byte[] payload = "abc".getBytes(StandardCharsets.UTF_8);
    router.route(roomId, payload);
    payload[0] = 'Z';

    await().untilAsserted(() -> assertThat(secondSaw).containsExactly("abc"));
  }
}
