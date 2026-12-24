package com.caseintake.llm;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * A daily token budget, counted from the usage the provider reports (input, output and thought tokens). Calls
 * are refused once the day's budget is spent; the count starts again on a new day in the configured zone.
 *
 * <p>The budget is checked before a call and charged after it, so the last call of a day may go over by its own
 * size. Tokens of failed calls count too when the provider reports them (an incomplete answer). The count lives in
 * this object, so it covers one run of the program unless the caller carries it over.
 */
public final class TokenBudget {

    private final long tokensPerDay;
    private final Clock clock;
    private final ZoneId zone;
    private LocalDate day;
    private long used;

    /** @param tokensPerDay at least 1 */
    public TokenBudget(long tokensPerDay, Clock clock, ZoneId zone) {
        if (tokensPerDay < 1) {
            throw new IllegalArgumentException("tokensPerDay must be at least 1");
        }
        this.tokensPerDay = tokensPerDay;
        this.clock = clock;
        this.zone = zone;
        this.day = today();
    }

    /** @throws ModelCallException of kind {@code BUDGET_EXHAUSTED} if today's budget is spent */
    public synchronized void checkAvailable() throws ModelCallException {
        rollOver();
        if (used >= tokensPerDay) {
            throw new ModelCallException(ModelCallException.Kind.BUDGET_EXHAUSTED, "The daily token budget of "
                    + tokensPerDay + " tokens is spent (" + used + " used on " + day + "); no call was made");
        }
    }

    /** Adds what a call consumed; unreported counts add nothing. */
    public synchronized void charge(ModelResponse.Usage usage) {
        rollOver();
        used += total(usage);
    }

    public synchronized long usedToday() {
        rollOver();
        return used;
    }

    public long tokensPerDay() {
        return tokensPerDay;
    }

    static long total(ModelResponse.Usage usage) {
        return orZero(usage.inputTokens()) + orZero(usage.outputTokens()) + orZero(usage.thoughtTokens());
    }

    private void rollOver() {
        LocalDate today = today();
        if (!today.equals(day)) {
            day = today;
            used = 0;
        }
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), zone);
    }

    private static long orZero(Integer n) {
        return n == null ? 0 : n;
    }
}
