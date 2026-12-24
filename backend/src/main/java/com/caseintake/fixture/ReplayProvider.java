package com.caseintake.fixture;

import com.caseintake.llm.LlmProvider;
import com.caseintake.llm.ModelCallException;
import com.caseintake.llm.ModelRequest;
import com.caseintake.llm.ModelResponse;
import com.caseintake.llm.RawExchange;
import com.caseintake.llm.ResponseDecoder;

/**
 * A provider that answers from a recording and never touches the network: it decodes the recorded exchange with
 * the decoder of the provider that recorded it. Plugged into the same executor and {@code DocumentExtractor} as a
 * live provider, so replay runs exactly the live processing after decoding.
 */
public final class ReplayProvider implements LlmProvider {

    private final RawExchange exchange;
    private final ResponseDecoder decoder;

    public ReplayProvider(RawExchange exchange, ResponseDecoder decoder) {
        this.exchange = exchange;
        this.decoder = decoder;
    }

    /** The recorded provider's name, not the configured one. */
    @Override
    public String name() {
        return exchange.provider();
    }

    @Override
    public String model() {
        return exchange.model();
    }

    @Override
    public ModelResponse complete(ModelRequest request) throws ModelCallException {
        return decoder.decode(exchange);
    }

    @Override
    public String toString() {
        return "ReplayProvider[" + exchange.provider() + "/" + exchange.model() + "]";
    }
}
