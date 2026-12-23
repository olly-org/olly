package io.github.olly_org.olly.realtime.pubsub;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link PubSub} adapter backed by Redis 7+ / Valkey sharded pub/sub ({@code SPUBLISH} / {@code
 * SSUBSCRIBE}). Reference-counts local listeners per channel, dispatches off the Netty event loop
 * to keep I/O non-blocking, and isolates listener failures.
 */
final class RedisPubSub implements PubSub, AutoCloseable {
  private static final Logger logger = LoggerFactory.getLogger(RedisPubSub.class);
  private static final RedisCodec<String, byte[]> CODEC =
      RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE);

  private final String channelPrefix;
  private final StatefulRedisConnection<String, byte[]> publishConnection;
  private final StatefulRedisPubSubConnection<String, byte[]> subscribeConnection;
  private final Map<String, List<Consumer<byte[]>>> listeners = new ConcurrentHashMap<>();
  private final Object subscriptionLock = new Object();
  private final ExecutorService deliveryExecutor =
      Executors.newSingleThreadExecutor(Thread.ofVirtual().name("redis-pubsub-", 0).factory());
  private final AtomicBoolean closed = new AtomicBoolean(false);

  RedisPubSub(RedisClient client, String keyPrefix) {
    this.channelPrefix = keyPrefix + ":ch:";
    this.publishConnection = client.connect(CODEC);
    this.subscribeConnection = client.connectPubSub(CODEC);
    this.subscribeConnection.addListener(
        new RedisPubSubAdapter<>() {
          @Override
          public void smessage(String fullChannel, byte[] message) {
            dispatch(fullChannel, message);
          }
        });
  }

  @Override
  public void publish(String channel, byte[] payload) {
    if (closed.get()) {
      return;
    }
    publishConnection.sync().spublish(fullChannel(channel), Arrays.copyOf(payload, payload.length));
  }

  @Override
  public Subscription subscribe(String channel, Consumer<byte[]> listener) {
    String key = fullChannel(channel);
    synchronized (subscriptionLock) {
      List<Consumer<byte[]>> channelListeners = listeners.get(key);
      if (channelListeners == null) {
        channelListeners = new CopyOnWriteArrayList<>();
        channelListeners.add(listener);
        listeners.put(key, channelListeners);
        subscribeConnection.sync().ssubscribe(key);
      } else {
        channelListeners.add(listener);
      }
    }

    AtomicBoolean unsubscribed = new AtomicBoolean(false);
    return () -> {
      if (!unsubscribed.compareAndSet(false, true)) {
        return;
      }
      synchronized (subscriptionLock) {
        List<Consumer<byte[]>> current = listeners.get(key);
        if (current != null) {
          current.remove(listener);
          if (current.isEmpty()) {
            listeners.remove(key);
            if (!closed.get() && subscribeConnection.isOpen()) {
              subscribeConnection.sync().sunsubscribe(key);
            }
          }
        }
      }
    };
  }

  private void dispatch(String fullChannel, byte[] message) {
    List<Consumer<byte[]>> current = listeners.get(fullChannel);
    if (current == null || current.isEmpty() || closed.get()) {
      return;
    }
    byte[] snapshot = Arrays.copyOf(message, message.length);
    try {
      deliveryExecutor.execute(() -> {
        for (Consumer<byte[]> listener : current) {
          try {
            listener.accept(Arrays.copyOf(snapshot, snapshot.length));
          } catch (RuntimeException e) {
            logger.warn("Listener failed on Redis channel {}", fullChannel, e);
          }
        }
      });
    } catch (RejectedExecutionException ignored) {
      // PubSub is shutting down; ignore in-flight callbacks.
    }
  }

  private String fullChannel(String channel) {
    return channelPrefix + channel;
  }

  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) {
      return;
    }
    listeners.clear();
    deliveryExecutor.shutdownNow();
    subscribeConnection.close();
    publishConnection.close();
  }
}
