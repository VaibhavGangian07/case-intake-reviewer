package com.caseintake.llm;

import com.caseintake.llm.CallAttempt.Outcome;
import com.caseintake.llm.ModelCallException.Kind;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Runs one logical model call under the call policy: the only place that decides whether to wait, call again or
 * give up. Per attempt, in order:
 * <ol>
 *   <li>refuse if the daily token budget is spent (no request is sent);</li>
 *   <li>wait for a slot under the requests-per-minute limit;</li>
 *   <li>make exactly one provider call and charge its token usage to the budget;</li>
 *   <li>let the caller's {@link ResponseHandler} accept the answer or reject it as unusable;</li>
 *   <li>tell the {@link AttemptListener}, then either return, wait and try again, or throw.</li>
 * </ol>
 * Transport and content retries share one attempt count, so a call never makes more than
 * {@link CallPolicy#maxAttempts()} requests. A provider must not retry by itself.
 */
public final class ModelCallExecutor {

    /** Turns a finished answer into what the caller needs, or rejects the whole answer as unusable. */
    @FunctionalInterface
    public interface ResponseHandler<T> {
        T handle(ModelResponse response) throws ResponseRejectedException;
    }

    private final LlmProvider provider;
    private final CallPolicy policy;
    private final RequestRateLimiter rateLimiter;
    private final TokenBudget budget;
    private final Clock clock;
    private final Sleeper sleeper;
    private final AttemptListener listener;

    /**
     * @param rateLimiter null for no requests-per-minute limit
     * @param budget      null for no daily token budget
     */
    public ModelCallExecutor(LlmProvider provider, CallPolicy policy, RequestRateLimiter rateLimiter, TokenBudget budget,
                             Clock clock, Sleeper sleeper, AttemptListener listener) {
        this.provider = provider;
        this.policy = policy;
        this.rateLimiter = rateLimiter;
        this.budget = budget;
        this.clock = clock;
        this.sleeper = sleeper;
        this.listener = listener;
    }

    /** One attempt, no limits, no waiting: a bare provider call. */
    public static ModelCallExecutor singleAttempt(LlmProvider provider) {
        return new ModelCallExecutor(provider, CallPolicy.singleAttempt(), null, null, Clock.systemUTC(), Sleeper.SYSTEM,
                AttemptListener.NONE);
    }

    public LlmProvider provider() {
        return provider;
    }

    public <T> T execute(String callId, ModelRequest request, ResponseHandler<T> handler) throws ModelCallException {
        for (int attempt = 1; ; attempt++) {
            if (budget != null) {
                budget.checkAvailable();
            }
            waitForSlot(callId);
            Instant started = clock.instant();
            ModelResponse response = null;
            ModelCallException failure;
            try {
                int number = attempt;
                response = provider.complete(request,
                        exchange -> listener.exchangeCompleted(callId, number, request, exchange));
                charge(response.usage());
                T result = handler.handle(response);
                listener.attemptEnded(new CallAttempt(callId, attempt, started, since(started), Outcome.SUCCEEDED, request,
                        Optional.of(response), Optional.empty(), Optional.empty()));
                return result;
            } catch (ResponseRejectedException e) {
                failure = new ModelCallException(Kind.UNUSABLE_RESPONSE, e.getMessage(), null, null, response.usage(), e);
            } catch (ModelCallException e) {
                e.usage().ifPresent(this::charge);
                failure = e;
            }
            Optional<Duration> wait = nextWait(failure, attempt);
            listener.attemptEnded(new CallAttempt(callId, attempt, started, since(started),
                    response == null ? Outcome.FAILED : Outcome.REJECTED, request, Optional.ofNullable(response),
                    Optional.of(failure), wait));
            if (wait.isEmpty()) {
                throw finalFailure(failure, attempt);
            }
            sleep(wait.get(), callId);
        }
    }

    /** The wait before another attempt, or empty if there must be none. */
    private Optional<Duration> nextWait(ModelCallException failure, int attempt) {
        if (attempt >= policy.maxAttempts() || !policy.isRetryable(failure.kind())) {
            return Optional.empty();
        }
        Optional<Duration> retryAfter = failure.retryAfter();
        if (retryAfter.isPresent()) {
            return retryAfter.get().compareTo(policy.maxRetryAfter()) > 0 ? Optional.empty() : retryAfter;
        }
        return Optional.of(policy.backoffBefore(attempt + 1));
    }

    private ModelCallException finalFailure(ModelCallException failure, int attempts) {
        StringBuilder message = new StringBuilder(failure.getMessage());
        failure.retryAfter().filter(d -> d.compareTo(policy.maxRetryAfter()) > 0 && policy.isRetryable(failure.kind()))
                .ifPresent(d -> message.append(" (the provider asked to wait ").append(d.toSeconds())
                        .append(" s, more than the ").append(policy.maxRetryAfter().toSeconds()).append(" s allowed)"));
        if (attempts > 1) {
            message.append(" (gave up after ").append(attempts).append(" attempts)");
        }
        return message.toString().equals(failure.getMessage()) ? failure : failure.withMessage(message.toString());
    }

    private void charge(ModelResponse.Usage usage) {
        if (budget != null) {
            budget.charge(usage);
        }
    }

    private void waitForSlot(String callId) throws ModelCallException {
        if (rateLimiter == null) return;
        try {
            rateLimiter.acquire();
        } catch (InterruptedException e) {
            throw interrupted(callId);
        }
    }

    private void sleep(Duration duration, String callId) throws ModelCallException {
        try {
            sleeper.sleep(duration);
        } catch (InterruptedException e) {
            throw interrupted(callId);
        }
    }

    private static ModelCallException interrupted(String callId) {
        Thread.currentThread().interrupt();
        return new ModelCallException(Kind.TRANSPORT, callId + ": interrupted while waiting to call the model");
    }

    private Duration since(Instant started) {
        return Duration.between(started, clock.instant());
    }
}
