package com.caseintake.llm;

/**
 * Receives the raw exchange of a provider call as soon as it ends and before the response is decoded, so even a
 * response that cannot be decoded is seen. An exception thrown here ends the call: an exchange that could not be
 * recorded must not be used.
 */
@FunctionalInterface
public interface ExchangeObserver {

    ExchangeObserver NONE = exchange -> {
    };

    void exchangeCompleted(RawExchange exchange);
}
