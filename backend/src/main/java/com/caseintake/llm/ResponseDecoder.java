package com.caseintake.llm;

/**
 * Turns one provider's raw exchange into a provider-neutral {@link ModelResponse}. Live calls and replay use the
 * same decoder, so a recorded exchange decodes exactly as it did when it was live.
 */
@FunctionalInterface
public interface ResponseDecoder {

    ModelResponse decode(RawExchange exchange) throws ModelCallException;
}
