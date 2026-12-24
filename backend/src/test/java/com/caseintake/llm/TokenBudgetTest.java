package com.caseintake.llm;

import com.caseintake.llm.ModelCallException.Kind;
import com.caseintake.llm.ModelResponse.Usage;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TokenBudgetTest {

    private final FakeTime time = new FakeTime(Instant.parse("2026-12-25T10:00:00Z"));

    @Test
    void countsInputOutputAndThoughtTokens() {
        TokenBudget budget = new TokenBudget(10_000, time, ZoneOffset.UTC);
        budget.charge(new Usage(773, 1450, 0));
        budget.charge(new Usage(100, null, 25));
        budget.charge(Usage.UNKNOWN);
        assertThat(budget.usedToday()).isEqualTo(773 + 1450 + 100 + 25);
    }

    @Test
    void refusesOnceTheDayIsSpent() throws Exception {
        TokenBudget budget = new TokenBudget(3_000, time, ZoneOffset.UTC);
        budget.checkAvailable();
        budget.charge(new Usage(773, 1450, 0));
        budget.checkAvailable();               // 2,223 used: still under
        budget.charge(new Usage(773, 1450, 0)); // 4,446: over by the last call's own size
        assertThatThrownBy(budget::checkAvailable).isInstanceOfSatisfying(ModelCallException.class, e -> {
            assertThat(e.kind()).isEqualTo(Kind.BUDGET_EXHAUSTED);
            assertThat(e.getMessage()).contains("3000 tokens").contains("4446 used on 2026-12-25");
        });
    }

    @Test
    void startsAgainOnANewDayInTheConfiguredZone() throws Exception {
        TokenBudget budget = new TokenBudget(1_000, time, ZoneId.of("America/Los_Angeles"));
        budget.charge(new Usage(2_000, 0, 0));
        assertThatThrownBy(budget::checkAvailable).isInstanceOf(ModelCallException.class);
        time.advance(Duration.ofHours(13));    // 23:00 UTC = 15:00 in Los Angeles: same day there
        assertThatThrownBy(budget::checkAvailable).isInstanceOf(ModelCallException.class);
        time.advance(Duration.ofHours(9));     // 08:00 UTC next day = 00:00 in Los Angeles
        budget.checkAvailable();
        assertThat(budget.usedToday()).isZero();
    }

    @Test
    void needsAPositiveBudget() {
        assertThatThrownBy(() -> new TokenBudget(0, time, ZoneOffset.UTC)).isInstanceOf(IllegalArgumentException.class);
    }
}
