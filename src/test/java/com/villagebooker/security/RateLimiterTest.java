package com.villagebooker.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterTest {

    private static final Instant START = Instant.parse("2026-12-16T10:00:00Z");

    @Test
    void allowsTheLimitInOneWindowThenSaysHowLongToWait() {
        RateLimiter limiter = new RateLimiter(Clock.fixed(START, ZoneOffset.UTC), Duration.ofMinutes(1));

        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire("login|1.2.3.4", 3)).isZero();
        }
        assertThat(limiter.tryAcquire("login|1.2.3.4", 3)).isEqualTo(60);
        // another address or route has its own count
        assertThat(limiter.tryAcquire("login|5.6.7.8", 3)).isZero();
        assertThat(limiter.tryAcquire("register|1.2.3.4", 3)).isZero();
    }

    @Test
    void aNewWindowStartsAfterTheOldOneEnds() {
        MovableClock clock = new MovableClock(START);
        RateLimiter limiter = new RateLimiter(clock, Duration.ofMinutes(1));

        assertThat(limiter.tryAcquire("k", 1)).isZero();
        clock.now = START.plusSeconds(45);
        assertThat(limiter.tryAcquire("k", 1)).isEqualTo(15);
        clock.now = START.plusSeconds(60);
        assertThat(limiter.tryAcquire("k", 1)).isZero();
    }

    private static final class MovableClock extends Clock {

        private Instant now;

        private MovableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
