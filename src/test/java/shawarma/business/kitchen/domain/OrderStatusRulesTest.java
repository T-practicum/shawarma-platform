package shawarma.business.kitchen.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;

class OrderStatusRulesTest {

    private static final Instant NOW = Instant.parse("2026-11-08T12:00:00Z");
    private static final Set<String> ALLOWED_TRANSITIONS = Set.of(
            "ACCEPTED:COOKING",
            "COOKING:READY",
            "READY:COMPLETED",
            "ACCEPTED:CANCELLED",
            "COOKING:CANCELLED",
            "READY:CANCELLED");
    private static final Set<String> ALLOWED_CANCELLATIONS = Set.of(
            "ACCEPTED:OUT_OF_STOCK",
            "COOKING:OUT_OF_STOCK",
            "READY:OUT_OF_STOCK",
            "ACCEPTED:KITCHEN_OVERLOADED",
            "COOKING:KITCHEN_OVERLOADED",
            "READY:KITCHEN_OVERLOADED",
            "ACCEPTED:TECHNICAL_FAILURE",
            "COOKING:TECHNICAL_FAILURE",
            "READY:TECHNICAL_FAILURE",
            "ACCEPTED:CLIENT_CANCELLED",
            "READY:CLIENT_NO_SHOW");

    @ParameterizedTest
    @MethodSource("transitions")
    void allowsOnlyNextStageOrCancellationOfActiveOrder(OrderStatus current, OrderStatus target, boolean allowed) {
        assertThat(OrderStatusRules.canTransition(current, target)).isEqualTo(allowed);
    }

    static Stream<Arguments> transitions() {
        return Arrays.stream(OrderStatus.values())
                .flatMap(current -> Arrays.stream(OrderStatus.values())
                        .map(target ->
                                Arguments.of(current, target, ALLOWED_TRANSITIONS.contains(current + ":" + target))));
    }

    @ParameterizedTest
    @MethodSource("cancellations")
    void cancellationReasonMustFitCurrentStage(OrderStatus current, CancellationReason reason, boolean allowed) {
        assertThat(OrderStatusRules.canCancel(current, reason, NOW.minusSeconds(1800), NOW))
                .isEqualTo(allowed);
    }

    static Stream<Arguments> cancellations() {
        return Arrays.stream(OrderStatus.values())
                .flatMap(current -> Arrays.stream(CancellationReason.values())
                        .map(reason ->
                                Arguments.of(current, reason, ALLOWED_CANCELLATIONS.contains(current + ":" + reason))));
    }

    @Test
    void noShowRequiresReadyTimeAndAllowsCancellationAtExactThirtyMinuteBoundary() {
        Instant readyAt = NOW.minusSeconds(1800);
        assertThat(OrderStatusRules.canCancel(OrderStatus.READY, CancellationReason.CLIENT_NO_SHOW, null, NOW))
                .isFalse();
        assertThat(OrderStatusRules.canCancel(
                        OrderStatus.READY, CancellationReason.CLIENT_NO_SHOW, readyAt, NOW.minusSeconds(1)))
                .isFalse();
        assertThat(OrderStatusRules.canCancel(
                        OrderStatus.READY, CancellationReason.CLIENT_NO_SHOW, readyAt, NOW.minusNanos(1000)))
                .isFalse();
        assertThat(OrderStatusRules.canCancel(OrderStatus.READY, CancellationReason.CLIENT_NO_SHOW, readyAt, NOW))
                .isTrue();
        assertThat(OrderStatusRules.canCancel(
                        OrderStatus.READY, CancellationReason.CLIENT_NO_SHOW, readyAt, NOW.plusNanos(1000)))
                .isTrue();
    }
}
