package com.caseintake.llm;

import com.caseintake.llm.ModelCallException.Kind;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * How many attempts one logical call may make and how long to wait between them. Deterministic: no jitter, so a
 * run and its tests always wait the same.
 *
 * <p>Retried, because another attempt can succeed: transport failures, HTTP 429, HTTP 5xx, a finished answer with
 * no text, and an answer the caller could not use (e.g. JSON that breaks the schema). Never retried: bad keys,
 * rejected requests, malformed provider bodies, answers cut off at the token limit (the same request would be cut
 * off again, at full cost) and a spent daily budget.
 *
 * @param maxAttempts      attempts per logical call, including the first; 1 turns retries off
 * @param initialBackoff   wait before the second attempt when the provider does not say how long
 * @param backoffMultiplier each further wait is the previous one times this
 * @param maxBackoff       upper bound for a computed wait
 * @param maxRetryAfter    longest {@code Retry-After} to honour; a longer one (typically a daily quota) ends the call
 */
public record CallPolicy(int maxAttempts, Duration initialBackoff, double backoffMultiplier, Duration maxBackoff,
                         Duration maxRetryAfter) {

    static final Set<Kind> RETRYABLE = EnumSet.of(Kind.TRANSPORT, Kind.RATE_LIMITED, Kind.PROVIDER_ERROR,
            Kind.EMPTY_OUTPUT, Kind.UNUSABLE_RESPONSE);

    public CallPolicy {
        Objects.requireNonNull(initialBackoff, "initialBackoff");
        Objects.requireNonNull(maxBackoff, "maxBackoff");
        Objects.requireNonNull(maxRetryAfter, "maxRetryAfter");
        if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts must be at least 1");
        if (backoffMultiplier < 1) throw new IllegalArgumentException("backoffMultiplier must be at least 1");
        if (initialBackoff.isNegative() || maxBackoff.isNegative() || maxRetryAfter.isNegative()) {
            throw new IllegalArgumentException("durations must not be negative");
        }
    }

    /** One attempt, no waiting: the behaviour of a bare provider. */
    public static CallPolicy singleAttempt() {
        return new CallPolicy(1, Duration.ZERO, 1, Duration.ZERO, Duration.ZERO);
    }

    public boolean isRetryable(Kind kind) {
        return RETRYABLE.contains(kind);
    }

    /** The wait before attempt {@code nextAttempt} (2, 3, ...) when the provider gives no Retry-After. */
    public Duration backoffBefore(int nextAttempt) {
        double millis = initialBackoff.toMillis() * Math.pow(backoffMultiplier, nextAttempt - 2);
        return millis >= maxBackoff.toMillis() ? maxBackoff : Duration.ofMillis(Math.round(millis));
    }
}
