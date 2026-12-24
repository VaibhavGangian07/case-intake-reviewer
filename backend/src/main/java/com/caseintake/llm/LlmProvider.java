package com.caseintake.llm;

/**
 * A language model behind one interface, so the extraction never depends on a provider's wire format. Switching
 * provider means constructing another implementation; nothing else changes.
 *
 * <p>An implementation makes exactly one call per {@link #complete} and never retries: rate limits and retries
 * are the caller's policy.
 */
public interface LlmProvider {

    /** Short provider name, the first half of the output's {@code provider/model}. */
    String name();

    /** The model this provider asks for. */
    String model();

    /** Sends one request and returns the finished answer, or throws if there is none. */
    ModelResponse complete(ModelRequest request) throws ModelCallException;

    /**
     * As {@link #complete(ModelRequest)}, and hands the raw exchange to {@code observer} before decoding it, so it
     * can be recorded. A provider that works over HTTP overrides this; the default sees no exchange.
     */
    default ModelResponse complete(ModelRequest request, ExchangeObserver observer) throws ModelCallException {
        return complete(request);
    }
}
