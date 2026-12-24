package com.caseintake.llm;

import com.caseintake.llm.CallAttempt.Outcome;
import com.caseintake.llm.ModelCallException.Kind;
import com.caseintake.llm.ModelResponse.Usage;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelCallExecutorTest {

    static final ModelRequest REQUEST = new ModelRequest("system", "input", JsonNodeFactory.instance.objectNode(), 100);
    static final CallPolicy POLICY = new CallPolicy(3, Duration.ofSeconds(2), 4, Duration.ofSeconds(60), Duration.ofSeconds(120));

    /** Plays a fixed script of answers and failures, one per call, and counts the calls. */
    static final class ScriptedProvider implements LlmProvider {
        private final Deque<Object> script = new ArrayDeque<>();
        int calls;

        ScriptedProvider then(Object step) {
            script.add(step);
            return this;
        }

        @Override
        public String name() {
            return "scripted";
        }

        @Override
        public String model() {
            return "m";
        }

        @Override
        public ModelResponse complete(ModelRequest request) throws ModelCallException {
            calls++;
            Object step = script.isEmpty() ? new AssertionError("unexpected call " + calls) : script.poll();
            if (step instanceof ModelCallException e) throw e;
            if (step instanceof Error e) throw e;
            return (ModelResponse) step;
        }
    }

    static ModelResponse ok(String text) {
        return new ModelResponse("scripted", "m", text, new Usage(100, 50, 0));
    }

    static ModelCallException failure(Kind kind) {
        return new ModelCallException(kind, "scripted " + kind);
    }

    static ModelCallException rateLimited(long retryAfterSeconds) {
        return new ModelCallException(Kind.RATE_LIMITED, "HTTP 429", 429, Duration.ofSeconds(retryAfterSeconds), null);
    }

    private final FakeTime time = new FakeTime();
    private final List<CallAttempt> attempts = new ArrayList<>();

    private ModelCallExecutor executor(LlmProvider provider, CallPolicy policy, RequestRateLimiter limiter, TokenBudget budget) {
        return new ModelCallExecutor(provider, policy, limiter, budget, time, time, attempts::add);
    }

    private ModelCallExecutor executor(LlmProvider provider) {
        return executor(provider, POLICY, null, null);
    }

    /** Accepts any answer whose text is not "bad". */
    private static String accept(ModelResponse r) throws ResponseRejectedException {
        if (r.text().equals("bad")) throw new ResponseRejectedException(List.of("not valid JSON"), null);
        return r.text();
    }

    @Test
    void aGoodFirstAnswerIsOneCallAndNoWait() throws Exception {
        ScriptedProvider p = new ScriptedProvider().then(ok("A"));
        assertThat(executor(p).execute("D01/extract", REQUEST, ModelCallExecutorTest::accept)).isEqualTo("A");
        assertThat(p.calls).isEqualTo(1);
        assertThat(time.sleeps).isEmpty();
        assertThat(attempts).singleElement().satisfies(a -> {
            assertThat(a.callId()).isEqualTo("D01/extract");
            assertThat(a.number()).isEqualTo(1);
            assertThat(a.outcome()).isEqualTo(Outcome.SUCCEEDED);
            assertThat(a.request()).isSameAs(REQUEST);
            assertThat(a.response()).isPresent();
            assertThat(a.failure()).isEmpty();
            assertThat(a.nextWait()).isEmpty();
        });
    }

    @Test
    void http429WaitsExactlyRetryAfterThenSucceeds() throws Exception {
        ScriptedProvider p = new ScriptedProvider().then(rateLimited(7)).then(ok("A"));
        assertThat(executor(p).execute("D01/extract", REQUEST, ModelCallExecutorTest::accept)).isEqualTo("A");
        assertThat(p.calls).isEqualTo(2);
        assertThat(time.sleeps).containsExactly(Duration.ofSeconds(7));
        assertThat(attempts).extracting(CallAttempt::number, CallAttempt::outcome)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(1, Outcome.FAILED), org.assertj.core.groups.Tuple.tuple(2, Outcome.SUCCEEDED));
        assertThat(attempts.get(0).nextWait()).contains(Duration.ofSeconds(7));
        assertThat(attempts.get(0).failure()).get().extracting(ModelCallException::kind).isEqualTo(Kind.RATE_LIMITED);
    }

    @Test
    void a429AskingForLongerThanAllowedEndsTheCallAtOnce() {
        ScriptedProvider p = new ScriptedProvider().then(rateLimited(3600));
        assertThatThrownBy(() -> executor(p).execute("D01/extract", REQUEST, ModelCallExecutorTest::accept))
                .isInstanceOfSatisfying(ModelCallException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.RATE_LIMITED);
                    assertThat(e.getMessage()).contains("asked to wait 3600 s, more than the 120 s allowed");
                });
        assertThat(p.calls).isEqualTo(1);
        assertThat(time.sleeps).isEmpty();
    }

    @Test
    void persistentServerErrorsStopAtMaxAttemptsWithBackoff() {
        ScriptedProvider p = new ScriptedProvider().then(failure(Kind.PROVIDER_ERROR)).then(failure(Kind.PROVIDER_ERROR))
                .then(failure(Kind.PROVIDER_ERROR));
        assertThatThrownBy(() -> executor(p).execute("D01/extract", REQUEST, ModelCallExecutorTest::accept))
                .isInstanceOfSatisfying(ModelCallException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.PROVIDER_ERROR);
                    assertThat(e.getMessage()).isEqualTo("scripted PROVIDER_ERROR (gave up after 3 attempts)");
                });
        assertThat(p.calls).isEqualTo(3);
        assertThat(time.sleeps).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(8));
        assertThat(attempts).extracting(CallAttempt::number).containsExactly(1, 2, 3);
        assertThat(attempts.get(2).nextWait()).isEmpty();
    }

    @Test
    void aTransientNetworkFailureIsRetried() throws Exception {
        ScriptedProvider p = new ScriptedProvider().then(failure(Kind.TRANSPORT)).then(ok("A"));
        assertThat(executor(p).execute("D01/extract", REQUEST, ModelCallExecutorTest::accept)).isEqualTo("A");
        assertThat(p.calls).isEqualTo(2);
        assertThat(time.sleeps).containsExactly(Duration.ofSeconds(2));
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = {"AUTHENTICATION", "REJECTED", "MALFORMED_RESPONSE", "INCOMPLETE"})
    void nonRetryableFailuresAreOneCall(Kind kind) {
        ScriptedProvider p = new ScriptedProvider().then(failure(kind));
        assertThatThrownBy(() -> executor(p).execute("D01/extract", REQUEST, ModelCallExecutorTest::accept))
                .isInstanceOfSatisfying(ModelCallException.class, e -> {
                    assertThat(e.kind()).isEqualTo(kind);
                    assertThat(e.getMessage()).isEqualTo("scripted " + kind);
                });
        assertThat(p.calls).isEqualTo(1);
        assertThat(time.sleeps).isEmpty();
    }

    @Test
    void anUnusableAnswerIsRetriedAsANewCall() throws Exception {
        ScriptedProvider p = new ScriptedProvider().then(ok("bad")).then(ok("A"));
        TokenBudget budget = new TokenBudget(1_000_000, time, ZoneOffset.UTC);
        assertThat(executor(p, POLICY, null, budget).execute("D01/extract", REQUEST, ModelCallExecutorTest::accept)).isEqualTo("A");
        assertThat(p.calls).isEqualTo(2);
        assertThat(attempts.get(0).outcome()).isEqualTo(Outcome.REJECTED);
        assertThat(attempts.get(0).response()).get().extracting(ModelResponse::text).isEqualTo("bad");
        assertThat(attempts.get(0).failure()).get().extracting(ModelCallException::kind).isEqualTo(Kind.UNUSABLE_RESPONSE);
        assertThat(budget.usedToday()).isEqualTo(300); // both answers cost tokens
    }

    @Test
    void anAlwaysUnusableAnswerFailsAfterMaxAttempts() {
        ScriptedProvider p = new ScriptedProvider().then(ok("bad")).then(ok("bad")).then(ok("bad"));
        assertThatThrownBy(() -> executor(p).execute("D01/extract", REQUEST, ModelCallExecutorTest::accept))
                .isInstanceOfSatisfying(ModelCallException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.UNUSABLE_RESPONSE);
                    assertThat(e.getMessage()).isEqualTo("not valid JSON (gave up after 3 attempts)");
                    assertThat(e.getCause()).isInstanceOf(ResponseRejectedException.class);
                });
        assertThat(p.calls).isEqualTo(3);
    }

    @Test
    void transportAndContentRetriesShareOneAttemptCount() {
        ScriptedProvider p = new ScriptedProvider().then(failure(Kind.TRANSPORT)).then(ok("bad")).then(rateLimited(1));
        assertThatThrownBy(() -> executor(p).execute("D01/extract", REQUEST, ModelCallExecutorTest::accept))
                .isInstanceOf(ModelCallException.class);
        assertThat(p.calls).isEqualTo(3);
    }

    @Test
    void maxAttemptsOneTurnsRetriesOff() {
        ScriptedProvider p = new ScriptedProvider().then(failure(Kind.PROVIDER_ERROR));
        CallPolicy once = new CallPolicy(1, Duration.ofSeconds(2), 4, Duration.ofSeconds(60), Duration.ofSeconds(120));
        assertThatThrownBy(() -> executor(p, once, null, null).execute("D01/extract", REQUEST, ModelCallExecutorTest::accept))
                .hasMessage("scripted PROVIDER_ERROR");
        assertThat(p.calls).isEqualTo(1);
    }

    @Test
    void aSpentBudgetMakesNoCallAtAll() throws Exception {
        ScriptedProvider p = new ScriptedProvider().then(ok("A")).then(ok("B"));
        TokenBudget budget = new TokenBudget(200, time, ZoneOffset.UTC);
        ModelCallExecutor executor = executor(p, POLICY, null, budget);
        executor.execute("D01/extract", REQUEST, ModelCallExecutorTest::accept);  // 150 used
        executor.execute("D02/extract", REQUEST, ModelCallExecutorTest::accept);  // 300 used: over
        assertThatThrownBy(() -> executor.execute("D03/extract", REQUEST, ModelCallExecutorTest::accept))
                .isInstanceOfSatisfying(ModelCallException.class, e -> assertThat(e.kind()).isEqualTo(Kind.BUDGET_EXHAUSTED));
        assertThat(p.calls).isEqualTo(2);
        assertThat(attempts).extracting(CallAttempt::callId).containsExactly("D01/extract", "D02/extract");
    }

    @Test
    void tokensOfAnIncompleteAnswerAreCharged() {
        ScriptedProvider p = new ScriptedProvider().then(new ModelCallException(Kind.INCOMPLETE, "cut off", 200, null,
                new Usage(4000, 16384, 0), null));
        TokenBudget budget = new TokenBudget(1_000_000, time, ZoneOffset.UTC);
        assertThatThrownBy(() -> executor(p, POLICY, null, budget).execute("D08/extract", REQUEST, ModelCallExecutorTest::accept))
                .isInstanceOf(ModelCallException.class);
        assertThat(budget.usedToday()).isEqualTo(20_384);
    }

    @Test
    void theRateLimitAppliesToEveryAttemptRetriesIncluded() throws Exception {
        ScriptedProvider p = new ScriptedProvider().then(failure(Kind.TRANSPORT)).then(ok("A")).then(ok("B"));
        RequestRateLimiter limiter = new RequestRateLimiter(2, time, time);
        ModelCallExecutor executor = executor(p, POLICY, limiter, null);
        executor.execute("D01/extract", REQUEST, ModelCallExecutorTest::accept); // 2 calls: t=0, t=2
        executor.execute("D02/extract", REQUEST, ModelCallExecutorTest::accept); // 3rd call waits for t=60
        assertThat(p.calls).isEqualTo(3);
        assertThat(time.sleeps).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(58));
    }

    @Test
    void anInterruptedWaitEndsTheCall() {
        ScriptedProvider p = new ScriptedProvider().then(failure(Kind.TRANSPORT));
        ModelCallExecutor executor = new ModelCallExecutor(p, POLICY, null, null, time,
                d -> { throw new InterruptedException(); }, attempts::add);
        try {
            assertThatThrownBy(() -> executor.execute("D01/extract", REQUEST, ModelCallExecutorTest::accept))
                    .isInstanceOfSatisfying(ModelCallException.class, e -> assertThat(e.getMessage()).contains("interrupted"));
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted(); // clear the flag for the next test
        }
        assertThat(p.calls).isEqualTo(1);
    }
}
