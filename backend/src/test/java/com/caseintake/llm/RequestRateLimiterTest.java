package com.caseintake.llm;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestRateLimiterTest {

    private final FakeTime time = new FakeTime();

    @Test
    void callsUpToTheLimitStartAtOnce() throws Exception {
        RequestRateLimiter limiter = new RequestRateLimiter(3, time, time);
        limiter.acquire();
        limiter.acquire();
        limiter.acquire();
        assertThat(time.sleeps).isEmpty();
    }

    @Test
    void theNextCallWaitsUntilTheOldestLeavesTheMinute() throws Exception {
        RequestRateLimiter limiter = new RequestRateLimiter(2, time, time);
        limiter.acquire();                      // t = 0
        time.advance(Duration.ofSeconds(10));
        limiter.acquire();                      // t = 10
        time.advance(Duration.ofSeconds(5));
        limiter.acquire();                      // t = 15: must wait for t = 60
        assertThat(time.sleeps).containsExactly(Duration.ofSeconds(45));
        limiter.acquire();                      // t = 60: must wait for t = 70 (second call leaves the window)
        assertThat(time.sleeps).containsExactly(Duration.ofSeconds(45), Duration.ofSeconds(10));
    }

    @Test
    void anIdleMinuteResetsTheWindow() throws Exception {
        RequestRateLimiter limiter = new RequestRateLimiter(1, time, time);
        limiter.acquire();
        time.advance(Duration.ofSeconds(60));
        limiter.acquire();
        assertThat(time.sleeps).isEmpty();
    }

    @Test
    void neverMoreThanTheLimitInAnySixtySeconds() throws Exception {
        RequestRateLimiter limiter = new RequestRateLimiter(4, time, time);
        java.util.List<java.time.Instant> starts = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            limiter.acquire();
            starts.add(time.instant());
            time.advance(Duration.ofSeconds(3));
        }
        for (java.time.Instant s : starts) {
            long inWindow = starts.stream().filter(o -> !o.isBefore(s) && o.isBefore(s.plusSeconds(60))).count();
            assertThat(inWindow).isLessThanOrEqualTo(4);
        }
    }

    @Test
    void needsAPositiveLimit() {
        assertThatThrownBy(() -> new RequestRateLimiter(0, time, time)).isInstanceOf(IllegalArgumentException.class);
    }
}
