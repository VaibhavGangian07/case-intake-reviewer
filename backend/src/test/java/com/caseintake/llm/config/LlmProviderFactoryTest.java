package com.caseintake.llm.config;

import com.caseintake.llm.CallPolicy;
import com.caseintake.llm.FakeTime;
import com.caseintake.llm.LlmProvider;
import com.caseintake.llm.ModelCallException;
import com.caseintake.llm.ModelCallExecutor;
import com.caseintake.llm.ModelRequest;
import com.caseintake.llm.ModelResponse;
import com.caseintake.llm.gemini.GeminiInteractionsProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LlmProviderFactoryTest {

    private static final Map<String, String> ENV = Map.of("GEMINI_API_KEY", "fake-key-for-tests");

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(LlmConfiguration.class);

    @Test
    void bindsAppLlmPropertiesWithDefaults() {
        runner.withPropertyValues("app.llm.provider=gemini", "app.llm.model=gemini-3.5-flash-lite").run(context -> {
            LlmProperties p = context.getBean(LlmProperties.class);
            assertThat(p.provider()).isEqualTo("gemini");
            assertThat(p.model()).isEqualTo("gemini-3.5-flash-lite");
            assertThat(p.limits().requestsPerMinute()).isEqualTo(10);
            assertThat(p.limits().tokensPerDay()).isEqualTo(1_000_000);
            assertThat(p.retry().maxAttempts()).isEqualTo(3);
            assertThat(context.getBean(LlmProviderFactory.class).callPolicy())
                    .isEqualTo(new CallPolicy(3, Duration.ofSeconds(2), 4, Duration.ofSeconds(60), Duration.ofSeconds(120)));
        });
    }

    @Test
    void configuredLimitsAndRetriesReachThePolicy() {
        runner.withPropertyValues("app.llm.retry.max-attempts=5", "app.llm.retry.initial-backoff=500ms",
                "app.llm.retry.backoff-multiplier=2", "app.llm.limits.requests-per-minute=4").run(context -> {
            CallPolicy policy = context.getBean(LlmProviderFactory.class).callPolicy();
            assertThat(policy.maxAttempts()).isEqualTo(5);
            assertThat(policy.backoffBefore(3)).isEqualTo(Duration.ofSeconds(1));
            assertThat(context.getBean(LlmProperties.class).limits().requestsPerMinute()).isEqualTo(4);
        });
    }

    @Test
    void theContextStartsWithoutAKey() {
        // No provider is created at startup, so no key is read.
        runner.run(context -> assertThat(context).hasNotFailed().hasSingleBean(LlmProviderFactory.class));
    }

    @Test
    void anUnsupportedProviderFailsAtStartup() {
        runner.withPropertyValues("app.llm.provider=openai").run(context -> assertThat(context).hasFailed()
                .getFailure().rootCause().hasMessageContaining("app.llm.provider 'openai' is not supported; supported: gemini"));
    }

    @Test
    void invalidLimitsFailAtStartup() {
        runner.withPropertyValues("app.llm.limits.day-zone=Mars/Base").run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("app.llm.limits.requests-per-minute=0").run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("app.llm.retry.max-attempts=0").run(context -> assertThat(context).hasFailed());
    }

    @Test
    void selectsGeminiWithTheConfiguredModel() {
        LlmProvider provider = new LlmProviderFactory(properties("gemini", "gemini-3.5-flash-lite"), ENV::get).createProvider();
        assertThat(provider).isInstanceOf(GeminiInteractionsProvider.class);
        assertThat(provider.name()).isEqualTo("gemini");
        assertThat(provider.model()).isEqualTo("gemini-3.5-flash-lite");
        assertThat(provider.toString()).doesNotContain("fake-key-for-tests");
    }

    @Test
    void anotherModelIsAConfigurationChange() {
        assertThat(new LlmProviderFactory(properties("gemini", "gemini-other-model"), ENV::get).createProvider().model())
                .isEqualTo("gemini-other-model");
        assertThat(new LlmProviderFactory(properties("gemini", " "), ENV::get).createProvider().model())
                .isEqualTo("gemini-3.5-flash-lite");
    }

    @Test
    void creatingAProviderWithoutTheKeyFailsNamingTheVariable() {
        LlmProviderFactory factory = new LlmProviderFactory(properties("gemini", null), name -> null);
        assertThatThrownBy(factory::createProvider).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GEMINI_API_KEY is not set");
    }

    // --- the executor the factory builds really applies the configured limits ---

    /** Answers every call with the same text and usage, and counts the calls. */
    static final class CountingProvider implements LlmProvider {
        int calls;

        @Override
        public String name() {
            return "counting";
        }

        @Override
        public String model() {
            return "m";
        }

        @Override
        public ModelResponse complete(ModelRequest request) {
            calls++;
            return new ModelResponse("counting", "m", "ok", new ModelResponse.Usage(400, 100, 0));
        }
    }

    private static final ModelRequest REQUEST = new ModelRequest("s", "i", JsonNodeFactory.instance.objectNode(), 10);

    @Test
    void theFactorysExecutorPacesCallsAtTheConfiguredRequestsPerMinute() throws Exception {
        LlmProperties p = new LlmProperties("gemini", null, Duration.ofSeconds(120), new LlmProperties.Limits(2, 1_000_000, "UTC"),
                new LlmProperties.Retry(3, Duration.ofSeconds(2), 4, Duration.ofSeconds(60), Duration.ofSeconds(120)));
        CountingProvider provider = new CountingProvider();
        FakeTime time = new FakeTime();
        ModelCallExecutor executor = new LlmProviderFactory(p, ENV::get).createExecutor(provider, a -> { }, time, time);

        for (String id : List.of("D01", "D02", "D03")) {
            executor.execute(id + "/extract", REQUEST, ModelResponse::text);
        }

        assertThat(provider.calls).isEqualTo(3);
        assertThat(time.sleeps).containsExactly(Duration.ofSeconds(60)); // the third call waits for a free slot
    }

    @Test
    void theFactorysExecutorStopsCallingOnceTheConfiguredDailyBudgetIsSpent() throws Exception {
        LlmProperties p = new LlmProperties("gemini", null, Duration.ofSeconds(120), new LlmProperties.Limits(10, 1_000, "UTC"),
                new LlmProperties.Retry(3, Duration.ofSeconds(2), 4, Duration.ofSeconds(60), Duration.ofSeconds(120)));
        CountingProvider provider = new CountingProvider();
        FakeTime time = new FakeTime();
        List<String> attempted = new ArrayList<>();
        ModelCallExecutor executor = new LlmProviderFactory(p, ENV::get)
                .createExecutor(provider, a -> attempted.add(a.callId()), time, time);

        executor.execute("D01/extract", REQUEST, ModelResponse::text); // 500 tokens
        executor.execute("D02/extract", REQUEST, ModelResponse::text); // 1,000: spent
        assertThatThrownBy(() -> executor.execute("D03/extract", REQUEST, ModelResponse::text))
                .isInstanceOfSatisfying(ModelCallException.class,
                        e -> assertThat(e.kind()).isEqualTo(ModelCallException.Kind.BUDGET_EXHAUSTED));
        assertThat(provider.calls).isEqualTo(2);
        assertThat(attempted).containsExactly("D01/extract", "D02/extract");
    }

    static LlmProperties properties(String provider, String model) {
        return new LlmProperties(provider, model, Duration.ofSeconds(120),
                new LlmProperties.Limits(10, 1_000_000, "UTC"),
                new LlmProperties.Retry(3, Duration.ofSeconds(2), 4, Duration.ofSeconds(60), Duration.ofSeconds(120)));
    }
}
