package com.villagebooker.security;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

// Fixed window counter per key (route + client IP), in memory: enough for one instance; with several instances each
// counts on its own, so the real limit is up to N times higher. Old windows are dropped as the map grows.
public class RateLimiter {

    private static final int CLEANUP_SIZE = 10_000;

    private record Window(long start, int count) {
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;
    private final long windowMillis;

    public RateLimiter(Clock clock, Duration window) {
        this.clock = clock;
        this.windowMillis = window.toMillis();
    }

    // 0 = allowed; otherwise how many seconds until the key may try again
    public long tryAcquire(String key, int limit) {
        long now = clock.millis();
        if (windows.size() > CLEANUP_SIZE) {
            windows.values().removeIf(w -> now - w.start() >= windowMillis);
        }
        Window window = windows.compute(key, (k, old) -> old == null || now - old.start() >= windowMillis
                ? new Window(now, 1)
                : new Window(old.start(), old.count() + 1));
        if (window.count() <= limit) {
            return 0;
        }
        return Math.max(1, (window.start() + windowMillis - now + 999) / 1000);
    }
}
