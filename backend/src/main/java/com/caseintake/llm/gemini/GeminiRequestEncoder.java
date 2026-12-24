package com.caseintake.llm.gemini;

import com.caseintake.llm.ModelRequest;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.UncheckedIOException;

/**
 * Builds the Interactions API request body, as the spike did:
 * <pre>
 * {"model": ..., "system_instruction": ..., "input": ...,
 *  "response_format": {"type": "text", "mime_type": "application/json", "schema": {...}},
 *  "generation_config": {"thinking_level": "minimal", "max_output_tokens": N},
 *  "store": false}
 * </pre>
 * No {@code temperature}: the API deprecates it for this model. {@code store: false} keeps the exchange off
 * Google's interaction history. The key is not part of the body; it travels in a header.
 */
public final class GeminiRequestEncoder {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final GeminiSettings settings;

    public GeminiRequestEncoder(GeminiSettings settings) {
        this.settings = settings;
    }

    public ObjectNode body(ModelRequest request) {
        ObjectNode body = JSON.createObjectNode()
                .put("model", settings.model())
                .put("system_instruction", request.systemInstruction())
                .put("input", request.input());
        ObjectNode format = body.putObject("response_format")
                .put("type", "text")
                .put("mime_type", "application/json");
        format.set("schema", request.responseSchema());
        body.putObject("generation_config")
                .put("thinking_level", settings.thinkingLevel())
                .put("max_output_tokens", request.maxOutputTokens());
        body.put("store", false);
        return body;
    }

    /** The exact bytes sent: compact UTF-8 JSON. */
    public byte[] encode(ModelRequest request) {
        try {
            return JSON.writeValueAsBytes(body(request));
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }
}
