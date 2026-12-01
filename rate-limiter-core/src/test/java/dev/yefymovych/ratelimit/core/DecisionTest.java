package dev.yefymovych.ratelimit.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class DecisionTest {

    @Test
    void permitHasZeroRetryAfter() {
        Decision decision = Decision.permit(10, 7);

        assertThat(decision.allowed()).isTrue();
        assertThat(decision.limit()).isEqualTo(10);
        assertThat(decision.remaining()).isEqualTo(7);
        assertThat(decision.retryAfter()).isEqualTo(Duration.ZERO);
    }

    @Test
    void rejectHasZeroRemaining() {
        Decision decision = Decision.reject(10, Duration.ofSeconds(3));

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.remaining()).isZero();
        assertThat(decision.retryAfter()).isEqualTo(Duration.ofSeconds(3));
    }

    @Test
    void contradictoryValuesAreRejected() {
        assertThatThrownBy(() -> Decision.permit(5, 6)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Decision.reject(5, Duration.ofSeconds(-1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Decision(true, 5, 1, Duration.ofSeconds(1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Decision(false, 5, 1, Duration.ofSeconds(1))).isInstanceOf(IllegalArgumentException.class);
    }
}
