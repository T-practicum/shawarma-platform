package shawarma.customer.order.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import shawarma.customer.order.domain.OrderLimits.Violation;

class OrderLimitsTest {

    private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");
    private static final Duration WINDOW = Duration.ofDays(30);
    private static final Duration RESTRICTION = Duration.ofHours(72);

    @Test
    void allowsExactLimitsAndRejectsOneExtraUnitOrKopeck() {
        var first = new OrderLimits(false, 0, 0, BigDecimal.ZERO, null, null, null);
        assertThat(first.check(30, new BigDecimal("4000"), NOW)).isEmpty();
        assertThat(first.check(30, new BigDecimal("4000.01"), NOW)).contains(Violation.AMOUNT);

        var returning = new OrderLimits(true, 1, 18, new BigDecimal("22000"), NOW.minusSeconds(60), null, null);
        assertThat(returning.check(12, new BigDecimal("13000.00"), NOW)).isEmpty();
        assertThat(returning.check(13, BigDecimal.ONE, NOW)).contains(Violation.QUANTITY);
        assertThat(returning.check(12, new BigDecimal("13000.01"), NOW)).contains(Violation.AMOUNT);
    }

    @Test
    void reportsOnlyTheHighestPriorityViolation() {
        var restricted = new OrderLimits(false, 1, 1, BigDecimal.ONE, NOW, NOW, NOW.minusSeconds(3600));
        var active = new OrderLimits(false, 1, 1, BigDecimal.ONE, NOW, null, null);
        var recent = new OrderLimits(false, 0, 0, BigDecimal.ZERO, NOW, null, null);
        var tooMuch = new BigDecimal("4320");

        assertThat(restricted.check(31, tooMuch, NOW)).contains(Violation.NO_SHOW);
        assertThat(active.check(31, tooMuch, NOW)).contains(Violation.ACTIVE_ORDERS);
        assertThat(recent.check(31, tooMuch, NOW)).contains(Violation.COOLDOWN);
        assertThat(recent.check(31, tooMuch, NOW.plusSeconds(60))).contains(Violation.QUANTITY);
        assertThat(recent.check(16, tooMuch, NOW.plusSeconds(60))).contains(Violation.AMOUNT);
    }

    @Test
    void firstOrderDoesNotRequireHistory() {
        var limits = new OrderLimits(false, 0, 0, BigDecimal.ZERO, null, null, null);
        assertThat(limits.maxOrders()).isOne();
        assertThat(limits.availableAmount()).isEqualByComparingTo("4000");
        assertThat(limits.availableQuantity()).isEqualTo(30);
        assertThat(limits.secondsUntilNextOrder(NOW)).isZero();
        assertThat(limits.restrictedUntil(NOW)).isEmpty();
    }

    @Test
    void subtractsActiveOrdersAndClampsLegacyExcess() {
        var limits = new OrderLimits(true, 1, 18, new BigDecimal("22000.01"), NOW, null, null);
        assertThat(limits.maxOrders()).isEqualTo(2);
        assertThat(limits.availableAmount()).isEqualByComparingTo("12999.99");
        assertThat(limits.availableQuantity()).isEqualTo(12);

        var legacy = new OrderLimits(true, 3, 35, new BigDecimal("36000"), NOW, null, null);
        assertThat(legacy.availableQuantity()).isZero();
        assertThat(legacy.availableAmount()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"0,60", "1,60", "1000000,59", "59999999,1", "60000000,0", "61000000,0"})
    void roundsRemainingSecondsUp(long elapsedMicros, long seconds) {
        var limits = new OrderLimits(true, 0, 0, BigDecimal.ZERO, NOW, null, null);
        assertThat(limits.secondsUntilNextOrder(NOW.plusNanos(elapsedMicros * 1000)))
                .isEqualTo(seconds);
    }

    @Test
    void secondNoShowStartsFullRestrictionEvenAtTheEndOfWindow() {
        var limits = withNoShows(NOW.minus(WINDOW).plusNanos(1000));
        Instant end = NOW.plus(RESTRICTION);
        assertThat(limits.restrictedUntil(end.minusNanos(1000))).contains(end);
        assertThat(limits.check(1, BigDecimal.ONE, end.minusNanos(1000))).contains(Violation.NO_SHOW);
        assertThat(limits.check(1, BigDecimal.ONE, end)).isEmpty();
        assertThat(limits.restrictedUntil(end)).isEmpty();
        assertThat(withNoShows(NOW).restrictedUntil(NOW)).contains(end);
    }

    @Test
    void oneNoShowOrExactlyThirtyDaysApartDoNotRestrict() {
        assertThat(withNoShows(null).restrictedUntil(NOW)).isEmpty();
        assertThat(withNoShows(NOW.minus(WINDOW)).restrictedUntil(NOW)).isEmpty();
    }

    private static OrderLimits withNoShows(Instant previous) {
        return new OrderLimits(true, 0, 0, BigDecimal.ZERO, NOW.minusSeconds(1800), NOW, previous);
    }
}
