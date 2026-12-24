package com.caseintake.pipeline;

import com.caseintake.llm.LlmProvider;

/**
 * Creates the live provider when a run first needs a model call. The default is the configured provider from
 * {@code LlmProviderFactory}, which reads the API key at that moment; a run that replays everything never asks.
 */
@FunctionalInterface
public interface LiveProviderSource {

    /** @throws IllegalStateException if the provider cannot be created, e.g. the key is not set */
    LlmProvider create();
}
