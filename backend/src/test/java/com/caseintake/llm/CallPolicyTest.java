package com.caseintake.llm;

import com.caseintake.llm.ModelCallException.Kind;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.EnumSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CallPolicyTest {

    private final CallPolicy policy = new CallPolicy(5, Duration.ofSeconds(2), 4, Duration.ofSeconds(60), Duration.ofSeconds(120));

    @Test
    void backoffGrowsByTheMultiplierUpToTheCap() {
        assertThat(policy.backoffBefore(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(policy.backoffBefore(3)).isEqualTo(Duration.ofSeconds(8));
        assertThat(policy.backoffBefore(4)).isEqualTo(Duration.ofSeconds(32));
        assertThat(policy.backoffBefore(5)).isEqualTo(Duration.ofSeconds(60));
        assertThat(policy.backoffBefore(50)).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void retriesOnlyWhatAnotherAttemptCanFix() {
        assertThat(EnumSet.allOf(Kind.class).stream().filter(policy::isRetryable))
                .containsExactlyInAnyOrder(Kind.TRANSPORT, Kind.RATE_LIMITED, Kind.PROVIDER_ERROR, Kind.EMPTY_OUTPUT,
                        Kind.UNUSABLE_RESPONSE);
    }

    @Test
    void singleAttemptNeverWaits() {
        CallPolicy single = CallPolicy.singleAttempt();
        assertThat(single.maxAttempts()).isEqualTo(1);
        assertThat(single.backoffBefore(2)).isEqualTo(Duration.ZERO);
    }

    @Test
    void rejectsNonsense() {
        assertThatThrownBy(() -> new CallPolicy(0, Duration.ZERO, 1, Duration.ZERO, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CallPolicy(3, Duration.ZERO, 0.5, Duration.ZERO, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CallPolicy(3, Duration.ofSeconds(-1), 2, Duration.ZERO, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }
}
