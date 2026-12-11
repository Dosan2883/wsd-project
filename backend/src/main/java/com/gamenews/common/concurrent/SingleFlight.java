package com.gamenews.common.concurrent;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Shares one in-progress result per key and removes it when its owner closes the flight. */
public final class SingleFlight<K, V> {
    private final ConcurrentMap<K, CompletableFuture<V>> active = new ConcurrentHashMap<>();

    public Flight join(K key) {
        var candidate = new CompletableFuture<V>();
        var existing = active.putIfAbsent(key, candidate);
        return new Flight(key, existing == null ? candidate : existing, existing == null);
    }

    public final class Flight implements AutoCloseable {
        private final K key;
        private final CompletableFuture<V> future;
        private final boolean owner;

        private Flight(K key, CompletableFuture<V> future, boolean owner) {
            this.key = key;
            this.future = future;
            this.owner = owner;
        }

        public boolean owner() { return owner; }
        public CompletableFuture<V> future() { return future; }
        public void complete(V value) { future.complete(value); }
        public void fail(Throwable error) { future.completeExceptionally(error); }

        @Override
        public void close() {
            if (owner) active.remove(key, future);
        }
    }
}
