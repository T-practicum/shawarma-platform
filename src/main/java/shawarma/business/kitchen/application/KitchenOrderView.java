package shawarma.business.kitchen.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import shawarma.business.kitchen.persistence.KitchenOrderRepository.OrderRow;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderItemSnapshot;
import shawarma.shared.order.OrderStatus;
import shawarma.shared.order.OrderType;

public record KitchenOrderView(
        long orderId,
        long placeId,
        Instant createdAt,
        Instant cookingStartedAt,
        Instant readyAt,
        Instant completedAt,
        Instant cancelledAt,
        CancellationReason cancellationReason,
        String cancellationComment,
        OrderStatus status,
        OrderType orderType,
        String customerName,
        BigDecimal totalAmount,
        List<OrderItemSnapshot> items) {

    public KitchenOrderView {
        items = List.copyOf(items);
    }

    static KitchenOrderView from(OrderRow order, List<OrderItemSnapshot> items) {
        return new KitchenOrderView(
                order.id(),
                order.placeId(),
                order.createdAt(),
                order.cookingStartedAt(),
                order.readyAt(),
                order.completedAt(),
                order.cancelledAt(),
                order.cancellationReason(),
                order.cancellationComment(),
                order.status(),
                order.orderType(),
                order.customerName(),
                order.totalAmount(),
                items);
    }
}
