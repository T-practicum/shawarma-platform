package shawarma.business.kitchen.domain;

import java.time.Duration;
import java.time.Instant;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;

/** Переходы заказа и условия ручной отмены в MVP. */
public final class OrderStatusRules {

    private static final Duration NO_SHOW_TIMEOUT = Duration.ofMinutes(30);

    private OrderStatusRules() {}

    public static boolean canTransition(OrderStatus current, OrderStatus target) {
        return switch (target) {
            case COOKING -> current == OrderStatus.ACCEPTED;
            case READY -> current == OrderStatus.COOKING;
            case COMPLETED -> current == OrderStatus.READY;
            case CANCELLED -> isActive(current);
            default -> false;
        };
    }

    public static boolean canCancel(OrderStatus current, CancellationReason reason, Instant readyAt, Instant now) {
        if (current == null || reason == null) {
            return false;
        }
        return switch (reason) {
            case OUT_OF_STOCK, KITCHEN_OVERLOADED, TECHNICAL_FAILURE -> isActive(current);
            case CLIENT_CANCELLED -> current == OrderStatus.ACCEPTED;
            case CLIENT_NO_SHOW ->
                current == OrderStatus.READY
                        && readyAt != null
                        && now != null
                        && !now.isBefore(readyAt.plus(NO_SHOW_TIMEOUT));
        };
    }

    private static boolean isActive(OrderStatus status) {
        return status == OrderStatus.ACCEPTED || status == OrderStatus.COOKING || status == OrderStatus.READY;
    }
}
