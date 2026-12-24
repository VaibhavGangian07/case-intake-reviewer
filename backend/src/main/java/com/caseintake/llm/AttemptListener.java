package com.caseintake.llm;

/**
 * Hears about every attempt, successful or not, right after it ends and before any wait. The fixture recorder
 * plugs in here, so retried and failed attempts are recorded too.
 */
@FunctionalInterface
public interface AttemptListener {

    AttemptListener NONE = attempt -> {
    };

    void attemptEnded(CallAttempt attempt);
}
