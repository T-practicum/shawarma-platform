package shawarma.customer.order.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/** Лимиты на активные заказы клиента за последние сутки, включая оформляемую корзину. */
public record OrderLimits(
        boolean hasCompleted,
        long activeOrders,
        long activeQuantity,
        BigDecimal activeAmount,
        Instant lastOrderAt,
        Instant lastNoShowAt,
        Instant previousNoShowAt) {

    public static final Duration ACTIVE_ORDER_WINDOW = Duration.ofHours(24);
    public static final long MAX_QUANTITY = 30;
    private static final BigDecimal FIRST_ORDER_AMOUNT = new BigDecimal("4000.00");
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("35000.00");
    private static final Duration ORDER_INTERVAL = Duration.ofMinutes(1);
    private static final Duration NO_SHOW_WINDOW = Duration.ofDays(30);
    private static final Duration RESTRICTION = Duration.ofHours(72);

    public enum Violation {
        NO_SHOW,
        ACTIVE_ORDERS,
        COOLDOWN,
        QUANTITY,
        AMOUNT
    }

    /** Возвращает первое нарушение в порядке приоритета для клиента. */
    public Optional<Violation> check(long quantity, BigDecimal subtotal, Instant now) {
        if (restrictedUntil(now).isPresent()) {
            return Optional.of(Violation.NO_SHOW);
        }
        if (activeOrders >= maxOrders()) {
            return Optional.of(Violation.ACTIVE_ORDERS);
        }
        if (secondsUntilNextOrder(now) > 0) {
            return Optional.of(Violation.COOLDOWN);
        }
        if (quantity > availableQuantity()) {
            return Optional.of(Violation.QUANTITY);
        }
        if (subtotal.compareTo(availableAmount()) > 0) {
            return Optional.of(Violation.AMOUNT);
        }
        return Optional.empty();
    }

    public int maxOrders() {
        return hasCompleted ? 2 : 1;
    }

    public BigDecimal maxAmount() {
        return hasCompleted ? MAX_AMOUNT : FIRST_ORDER_AMOUNT;
    }

    public BigDecimal availableAmount() {
        return maxAmount().subtract(activeAmount).max(BigDecimal.ZERO);
    }

    public long availableQuantity() {
        return Math.max(0, MAX_QUANTITY - activeQuantity);
    }

    public long secondsUntilNextOrder(Instant now) {
        if (lastOrderAt == null) {
            return 0;
        }
        Duration remaining = Duration.between(now, lastOrderAt.plus(ORDER_INTERVAL));
        if (!remaining.isPositive()) {
            return 0;
        }
        return remaining.getSeconds() + (remaining.getNano() == 0 ? 0 : 1);
    }

    public Optional<Instant> restrictedUntil(Instant now) {
        // Окно считаем на момент второй неявки, чтобы ограничение длилось полные 72 часа.
        if (previousNoShowAt == null
                || lastNoShowAt == null
                || !lastNoShowAt.isBefore(previousNoShowAt.plus(NO_SHOW_WINDOW))) {
            return Optional.empty();
        }
        Instant until = lastNoShowAt.plus(RESTRICTION);
        return now.isBefore(until) ? Optional.of(until) : Optional.empty();
    }
}
