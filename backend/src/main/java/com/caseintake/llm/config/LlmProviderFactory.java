package com.caseintake.llm.config;

import com.caseintake.llm.ApiKey;
import com.caseintake.llm.AttemptListener;
import com.caseintake.llm.CallPolicy;
import com.caseintake.llm.LlmProvider;
import com.caseintake.llm.ModelCallExecutor;
import com.caseintake.llm.RequestRateLimiter;
import com.caseintake.llm.ResponseDecoder;
import com.caseintake.llm.Sleeper;
import com.caseintake.llm.TokenBudget;
import com.caseintake.llm.gemini.GeminiInteractionsProvider;
import com.caseintake.llm.gemini.GeminiResponseDecoder;
import com.caseintake.llm.gemini.GeminiSettings;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;

/**
 * Turns {@link LlmProperties} into a provider and the executor that calls it. Switching provider is a change of
 * {@code app.llm.provider}; only providers that are actually integrated are listed.
 *
 * <p>The settings are checked when the factory is created, so a typo fails at startup. The API key is read only
 * when a provider is created, so the application (and replay) start without one.
 */
public final class LlmProviderFactory {

    /** Integrated providers: name to constructor from (properties, environment). */
    private static final Map<String, BiFunction<LlmProperties, UnaryOperator<String>, LlmProvider>> PROVIDERS = Map.of(
            "gemini", LlmProviderFactory::gemini);

    /** Decoders of integrated providers, by the provider name an exchange records. */
    private static final Map<String, ResponseDecoder> DECODERS = Map.of(
            "gemini", GeminiResponseDecoder::decode);

    /**
     * The decoder for exchanges recorded by {@code provider}, whatever provider is configured now: replay decodes
     * a recording with the decoder of the provider that made it.
     */
    public static Optional<ResponseDecoder> decoderFor(String provider) {
        return Optional.ofNullable(DECODERS.get(provider));
    }

    private final LlmProperties properties;
    private final UnaryOperator<String> environment;
    private final CallPolicy policy;
    private final ZoneId dayZone;

    public LlmProviderFactory(LlmProperties properties, UnaryOperator<String> environment) {
        this.properties = properties;
        this.environment = environment;
        if (!PROVIDERS.containsKey(properties.provider())) {
            throw new IllegalStateException("app.llm.provider '" + properties.provider() + "' is not supported; supported: "
                    + String.join(", ", new TreeSet<>(PROVIDERS.keySet())));
        }
        LlmProperties.Retry r = properties.retry();
        this.policy = new CallPolicy(r.maxAttempts(), r.initialBackoff(), r.backoffMultiplier(), r.maxBackoff(), r.maxRetryAfter());
        try {
            this.dayZone = ZoneId.of(properties.limits().dayZone());
        } catch (DateTimeException e) {
            throw new IllegalStateException("app.llm.limits.day-zone '" + properties.limits().dayZone() + "' is not a time zone", e);
        }
        if (properties.limits().requestsPerMinute() < 1 || properties.limits().tokensPerDay() < 1) {
            throw new IllegalStateException("app.llm.limits.requests-per-minute and tokens-per-day must be at least 1");
        }
    }

    public CallPolicy callPolicy() {
        return policy;
    }

    /** The configured provider; reads its API key now. */
    public LlmProvider createProvider() {
        return PROVIDERS.get(properties.provider()).apply(properties, environment);
    }

    /** A provider with the configured limits and retry policy, on the system clock. */
    public ModelCallExecutor createExecutor(AttemptListener listener) {
        return createExecutor(createProvider(), listener, Clock.systemUTC(), Sleeper.SYSTEM);
    }

    /** As {@link #createExecutor(AttemptListener)}, around a given provider and time source. */
    public ModelCallExecutor createExecutor(LlmProvider provider, AttemptListener listener, Clock clock, Sleeper sleeper) {
        LlmProperties.Limits limits = properties.limits();
        return new ModelCallExecutor(provider, policy,
                new RequestRateLimiter(limits.requestsPerMinute(), clock, sleeper),
                new TokenBudget(limits.tokensPerDay(), clock, dayZone),
                clock, sleeper, listener);
    }

    private static LlmProvider gemini(LlmProperties properties, UnaryOperator<String> environment) {
        GeminiSettings settings = GeminiSettings.defaults().withRequestTimeout(properties.requestTimeout());
        if (properties.model() != null && !properties.model().isBlank()) {
            settings = settings.withModel(properties.model().strip());
        }
        return new GeminiInteractionsProvider(settings, ApiKey.fromEnvironment(GeminiSettings.API_KEY_VARIABLE, environment));
    }
}
