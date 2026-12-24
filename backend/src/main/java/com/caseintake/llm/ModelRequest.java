package com.caseintake.llm;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;

/**
 * One provider-neutral request for structured output: instructions, the user input and the JSON Schema the
 * answer must follow. A provider translates it into its own wire format.
 *
 * @param systemInstruction what the model must do; contains no document text
 * @param input             the user turn: the document, delimited as untrusted data
 * @param responseSchema    JSON Schema of the JSON text the model must return
 * @param maxOutputTokens   upper bound for the answer
 */
public record ModelRequest(String systemInstruction, String input, JsonNode responseSchema, int maxOutputTokens) {

    public ModelRequest {
        Objects.requireNonNull(systemInstruction, "systemInstruction");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(responseSchema, "responseSchema");
        if (maxOutputTokens <= 0) {
            throw new IllegalArgumentException("maxOutputTokens must be positive");
        }
    }
}
