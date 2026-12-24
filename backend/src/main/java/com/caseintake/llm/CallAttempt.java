package com.caseintake.llm;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * One attempt of one logical call, as {@link AttemptListener}s see it: enough to name, record and audit every
 * request that was actually sent.
 *
 * @param callId      the logical call, e.g. {@code D01/extract}; the same for all its attempts
 * @param number      1 for the first attempt, 2 for the first retry, ...
 * @param request     what was sent; the same for every attempt of a call
 * @param response    the provider's answer, when there was one (also for a {@code REJECTED} attempt)
 * @param failure     why the attempt failed; empty when it succeeded
 * @param nextWait    the wait before the next attempt; empty when there is none
 */
public record CallAttempt(String callId, int number, Instant startedAt, Duration elapsed, Outcome outcome,
                          ModelRequest request, Optional<ModelResponse> response,
                          Optional<ModelCallException> failure, Optional<Duration> nextWait) {

    public enum Outcome {
        /** The answer was accepted. */
        SUCCEEDED,
        /** An answer arrived, but the caller could not use it. */
        REJECTED,
        /** The provider gave no answer. */
        FAILED
    }
}
