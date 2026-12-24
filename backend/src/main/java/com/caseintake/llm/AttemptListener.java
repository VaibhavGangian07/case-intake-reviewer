package com.caseintake.llm;

/**
 * Hears about every attempt, successful or not. The fixture recorder plugs in here, so retried and failed
 * attempts are recorded too: {@link #exchangeCompleted} as soon as the raw exchange exists (before decoding), then
 * {@link #attemptEnded} once the attempt's outcome is known (before any wait).
 */
@FunctionalInterface
public interface AttemptListener {

    AttemptListener NONE = attempt -> {
    };

    void attemptEnded(CallAttempt attempt);

    /**
     * The raw exchange of attempt {@code attempt} of {@code callId}, before it is decoded. Not called when no
     * request was sent (e.g. a spent budget). An exception thrown here ends the call.
     */
    default void exchangeCompleted(String callId, int attempt, ModelRequest request, RawExchange exchange) {
    }
}
