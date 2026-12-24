package com.caseintake.llm;

import java.time.Duration;
import java.util.Optional;

/**
 * A model call that produced no usable answer. The message is safe to log: it never contains the API key.
 * Providers never retry; {@link ModelCallExecutor} decides, by {@link Kind}, whether another attempt may help.
 */
public class ModelCallException extends Exception {

    /** Why the call failed, so callers can tell a quota problem from a broken response. */
    public enum Kind {
        /** The request could not be sent or the connection failed, including timeouts. */
        TRANSPORT,
        /** HTTP 429: rate limit or quota. {@link #retryAfter()} may say when to try again. */
        RATE_LIMITED,
        /** HTTP 401 or 403: the key is missing, wrong or not allowed. */
        AUTHENTICATION,
        /** Another 4xx: the provider rejected the request. */
        REJECTED,
        /** HTTP 5xx: the provider failed. */
        PROVIDER_ERROR,
        /** HTTP 200, but the body is not the provider's response format. */
        MALFORMED_RESPONSE,
        /** The model stopped before finishing, e.g. at the token limit, or the provider reported another state. */
        INCOMPLETE,
        /** The answer was finished but has no output text. */
        EMPTY_OUTPUT,
        /** The answer arrived but the caller could not use it, e.g. not the JSON the schema asked for. */
        UNUSABLE_RESPONSE,
        /** No call was made: the configured daily token budget is spent. */
        BUDGET_EXHAUSTED
    }

    private final Kind kind;
    private final Integer httpStatus;
    private final Duration retryAfter;
    private final ModelResponse.Usage usage;

    public ModelCallException(Kind kind, String message, Integer httpStatus, Duration retryAfter, Throwable cause) {
        this(kind, message, httpStatus, retryAfter, null, cause);
    }

    /**
     * @param usage tokens the failed call still consumed, where the provider reported them (e.g. an incomplete
     *              answer); null otherwise
     */
    public ModelCallException(Kind kind, String message, Integer httpStatus, Duration retryAfter,
                              ModelResponse.Usage usage, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.httpStatus = httpStatus;
        this.retryAfter = retryAfter;
        this.usage = usage;
    }

    public ModelCallException(Kind kind, String message) {
        this(kind, message, null, null, null, null);
    }

    public Kind kind() {
        return kind;
    }

    public Optional<Integer> httpStatus() {
        return Optional.ofNullable(httpStatus);
    }

    public Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfter);
    }

    public Optional<ModelResponse.Usage> usage() {
        return Optional.ofNullable(usage);
    }

    /** The same failure with another message, e.g. with the number of attempts added. */
    public ModelCallException withMessage(String message) {
        return new ModelCallException(kind, message, httpStatus, retryAfter, usage, getCause());
    }
}
