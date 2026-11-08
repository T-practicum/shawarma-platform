package shawarma.business.kitchen.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderItemSnapshot;
import shawarma.shared.order.OrderStatus;
import shawarma.shared.order.OrderType;

public record KitchenOrderView(long orderId, long placeId, Instant createdAt, Instant cookingStartedAt,
		Instant readyAt, Instant completedAt, Instant cancelledAt, CancellationReason cancellationReason,
		String cancellationComment, OrderStatus status, OrderType orderType, String customerName,
		BigDecimal totalAmount, List<OrderItemSnapshot> items) {

	public KitchenOrderView {
		items = List.copyOf(items);
	}
}
