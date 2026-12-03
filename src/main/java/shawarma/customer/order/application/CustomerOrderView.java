package shawarma.customer.order.application;

import shawarma.customer.order.domain.OrderReview;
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
        BigDecimal discountAmount,
        CancellationReason cancellationReason,
        String cancellationComment,
        Instant createdAt,
        Instant cookingStartedAt,
        Instant readyAt,
        Instant completedAt,
        Instant cancelledAt,
        OrderReview review,
        List<OrderItemSnapshot> items
) {
    public CustomerOrderView {
        items = List.copyOf(items);
    }
}

