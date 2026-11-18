package shawarma.customer.order.application;

import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderItemSnapshot;
import shawarma.shared.order.OrderStatus;
import shawarma.shared.order.OrderType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record CustomerOrderView(
        Long orderId,
        Long placeId,
        OrderStatus status,
        OrderType orderType,
        String customerName,
        BigDecimal totalAmount,
        CancellationReason cancellationReason,
        String cancellationComment,
        Instant createdAt,
        Instant cookingStartedAt,
        Instant readyAt,
        Instant completedAt,
        Instant cancelledAt,
        List<OrderItemSnapshot> items
) {
    public CustomerOrderView {
        items = List.copyOf(items);
    }
}

