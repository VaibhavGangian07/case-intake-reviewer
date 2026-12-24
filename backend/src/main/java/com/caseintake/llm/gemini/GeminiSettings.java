package com.caseintake.llm.gemini;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

/**
 * How to reach Gemini's Interactions API. The defaults are the configuration proven by the Checkpoint 1 spike.
 *
 * @param endpoint       the interactions endpoint; tests point it at a local server
 * @param apiRevision    value of the {@code Api-Revision} header
 * @param model          model id
 * @param thinkingLevel  {@code generation_config.thinking_level}
 * @param connectTimeout TCP connect timeout
 * @param requestTimeout whole-request timeout
 */
public record GeminiSettings(
        URI endpoint,
        String apiRevision,
        String model,
        String thinkingLevel,
        Duration connectTimeout,
        Duration requestTimeout) {

    public static final URI DEFAULT_ENDPOINT = URI.create("https://generativelanguage.googleapis.com/v1beta/interactions");
    public static final String DEFAULT_API_REVISION = "2026-05-20";
    public static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";
    public static final String DEFAULT_THINKING_LEVEL = "minimal";
    /** Environment variable that holds the key. */
    public static final String API_KEY_VARIABLE = "GEMINI_API_KEY";

    public GeminiSettings {
        Objects.requireNonNull(endpoint, "endpoint");
        Objects.requireNonNull(apiRevision, "apiRevision");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(thinkingLevel, "thinkingLevel");
        Objects.requireNonNull(connectTimeout, "connectTimeout");
        Objects.requireNonNull(requestTimeout, "requestTimeout");
    }

    public static GeminiSettings defaults() {
        return new GeminiSettings(DEFAULT_ENDPOINT, DEFAULT_API_REVISION, DEFAULT_MODEL, DEFAULT_THINKING_LEVEL,
                Duration.ofSeconds(20), Duration.ofSeconds(120));
    }

    public GeminiSettings withEndpoint(URI newEndpoint) {
        return new GeminiSettings(newEndpoint, apiRevision, model, thinkingLevel, connectTimeout, requestTimeout);
    }

    public GeminiSettings withModel(String newModel) {
        return new GeminiSettings(endpoint, apiRevision, newModel, thinkingLevel, connectTimeout, requestTimeout);
    }

    public GeminiSettings withRequestTimeout(Duration timeout) {
        return new GeminiSettings(endpoint, apiRevision, model, thinkingLevel, connectTimeout, timeout);
    }
}
