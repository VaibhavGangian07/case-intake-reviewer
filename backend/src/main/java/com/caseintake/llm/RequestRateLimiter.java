package com.caseintake.llm;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Keeps call starts under a requests-per-minute limit with a sliding 60-second window: the next call may start
 * once fewer than {@code limit} calls started in the last minute. Retries count like any other call.
 * One instance is shared by every call of a run.
 */
public final class RequestRateLimiter {

    static final Duration WINDOW = Duration.ofMinutes(1);

    private final int limit;
    private final Clock clock;
    private final Sleeper sleeper;
    private final Deque<Instant> starts = new ArrayDeque<>();

    /** @param requestsPerMinute at least 1 */
    public RequestRateLimiter(int requestsPerMinute, Clock clock, Sleeper sleeper) {
        if (requestsPerMinute < 1) {
            throw new IllegalArgumentException("requestsPerMinute must be at least 1");
        }
        this.limit = requestsPerMinute;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    /** Waits until a call may start, then counts it as started now. */
    public synchronized void acquire() throws InterruptedException {
        while (true) {
            Instant now = clock.instant();
            while (!starts.isEmpty() && !starts.peekFirst().plus(WINDOW).isAfter(now)) {
                starts.removeFirst();
            }
            if (starts.size() < limit) {
                starts.addLast(now);
                return;
            }
            sleeper.sleep(Duration.between(now, starts.peekFirst().plus(WINDOW)));
        }
    }

    public int requestsPerMinute() {
        return limit;
    }
}
