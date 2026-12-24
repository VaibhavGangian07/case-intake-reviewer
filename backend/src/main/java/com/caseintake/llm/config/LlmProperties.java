package com.caseintake.llm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * The {@code app.llm.*} settings: which provider and model, its limits and the retry policy. The default limits and
 * retry numbers are initial application settings, not confirmed Gemini account quotas: set them to your project's
 * quotas. The API key is never a setting; it comes from the provider's environment variable.
 *
 * @param provider       provider name, e.g. {@code gemini}
 * @param model          model id; empty for the provider's default
 * @param requestTimeout timeout of one HTTP request
 */
@ConfigurationProperties("app.llm")
public record LlmProperties(
        @DefaultValue("gemini") String provider,
        String model,
        @DefaultValue("120s") Duration requestTimeout,
        @DefaultValue Limits limits,
        @DefaultValue Retry retry) {

    /**
     * @param requestsPerMinute calls (retries included) that may start in any 60 seconds
     * @param tokensPerDay      tokens (input, output and thought, as reported) per day
     * @param dayZone           time zone in which the token day starts, e.g. {@code UTC}
     */
    public record Limits(
            @DefaultValue("10") int requestsPerMinute,
            @DefaultValue("1000000") long tokensPerDay,
            @DefaultValue("UTC") String dayZone) {
    }

    /**
     * @param maxAttempts       attempts per document, the first included; 1 turns retries off
     * @param initialBackoff    wait before the second attempt when the provider gives no Retry-After
     * @param backoffMultiplier growth of each further wait
     * @param maxBackoff        longest computed wait
     * @param maxRetryAfter     longest Retry-After to honour; longer ends the call
     */
    public record Retry(
            @DefaultValue("3") int maxAttempts,
            @DefaultValue("2s") Duration initialBackoff,
            @DefaultValue("4") double backoffMultiplier,
            @DefaultValue("60s") Duration maxBackoff,
            @DefaultValue("120s") Duration maxRetryAfter) {
    }
}
