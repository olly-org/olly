package io.github.olly_org.olly.realtime.pubsub;

import io.lettuce.core.RedisClient;

public final class TestPubSub {
  private TestPubSub() {}

  public static AutoCloseablePubSub redis(RedisClient client, String keyPrefix) {
    RedisPubSub pubSub = new RedisPubSub(client, keyPrefix);
    return new AutoCloseablePubSub(pubSub);
  }

  public static final class AutoCloseablePubSub implements PubSub, AutoCloseable {
    private final RedisPubSub delegate;

    private AutoCloseablePubSub(RedisPubSub delegate) {
      this.delegate = delegate;
    }

    @Override
    public void publish(String channel, byte[] payload) {
      delegate.publish(channel, payload);
    }

    @Override
    public Subscription subscribe(String channel, java.util.function.Consumer<byte[]> listener) {
      return delegate.subscribe(channel, listener);
    }

    @Override
    public void close() {
      delegate.close();
    }
  }
}
