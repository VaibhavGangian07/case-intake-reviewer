package com.caseintake.llm;

import java.util.Objects;

/**
 * A provider-neutral, complete answer: the model's output text, which should be the JSON the schema asked for.
 * Only a finished answer becomes a {@code ModelResponse}; anything else is a {@link ModelCallException}.
 *
 * @param provider short provider name, e.g. {@code gemini}
 * @param model    the model that answered, as the provider reports it
 * @param text     the output text; never blank
 * @param usage    token counts, where the provider reports them
 */
public record ModelResponse(String provider, String model, String text, Usage usage) {

    public ModelResponse {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(usage, "usage");
    }

    /** {@code provider/model}, the form the output schema's {@code model} property asks for. */
    public String qualifiedModel() {
        return provider + "/" + model;
    }

    /** Token counts; null where the provider did not report one. */
    public record Usage(Integer inputTokens, Integer outputTokens, Integer thoughtTokens) {
        public static final Usage UNKNOWN = new Usage(null, null, null);
    }
}
