package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import shawarma.customer.order.application.CustomerOrderView;
import shawarma.shared.menu.ModifierType;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.ModifierSnapshot;
import shawarma.shared.order.OrderItemSnapshot;
import shawarma.shared.order.OrderStatus;
import shawarma.shared.order.OrderType;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CustomerOrderResponse(
        @JsonProperty("order_id") Long orderId,
        @JsonProperty("place_id") Long placeId,
        OrderStatus status,
        @JsonProperty("order_type") OrderType orderType,
        @JsonProperty("customer_name") String customerName,
        @JsonProperty("total_amount") BigDecimal totalAmount,
        @JsonProperty("subtotal_amount") BigDecimal subtotalAmount,
        @JsonProperty("discount_amount") BigDecimal discountAmount,
        @JsonProperty("cancellation_reason") CancellationReason cancellationReason,
        @JsonProperty("cancellation_comment") String cancellationComment,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("cooking_started_at") Instant cookingStartedAt,
        @JsonProperty("ready_at") Instant readyAt,
        @JsonProperty("completed_at") Instant completedAt,
        @JsonProperty("cancelled_at") Instant cancelledAt,
        OrderReviewResponse review,
        List<ItemResponse> items) {

    public CustomerOrderResponse {
        items = List.copyOf(items);
    }

    public static CustomerOrderResponse from(CustomerOrderView order) {
        return new CustomerOrderResponse(
                order.orderId(),
                order.placeId(),
                order.status(),
                order.orderType(),
                order.customerName(),
                order.totalAmount(),
                order.totalAmount().add(order.discountAmount()),
                order.discountAmount(),
                order.cancellationReason(),
                order.cancellationComment(),
                order.createdAt(),
                order.cookingStartedAt(),
                order.readyAt(),
                order.completedAt(),
                order.cancelledAt(),
                OrderReviewResponse.from(order.review()),
                order.items().stream().map(ItemResponse::from).toList());
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record ItemResponse(
            @JsonProperty("menu_item_id") Long menuItemId,
            @JsonProperty("dish_name") String dishName,
            @JsonProperty("base_price") BigDecimal basePrice,
            int quantity,
            BigDecimal subtotal,
            @JsonProperty("modifiers_snapshot") List<ModifierResponse> modifiersSnapshot) {

        public ItemResponse {
            if (modifiersSnapshot != null) {
                modifiersSnapshot = List.copyOf(modifiersSnapshot);
            }
        }

        public static ItemResponse from(OrderItemSnapshot item) {
            return new ItemResponse(
                    item.menuItemId(),
                    item.dishName(),
                    item.basePrice(),
                    item.quantity(),
                    item.subtotal(),
                    item.modifiersSnapshot() == null
                            ? null
                            : item.modifiersSnapshot().stream()
                                    .map(ModifierResponse::from)
                                    .toList());
        }
    }

    public record ModifierResponse(ModifierType type, String name, BigDecimal price) {

        public static ModifierResponse from(ModifierSnapshot modifier) {
            return new ModifierResponse(modifier.type(), modifier.name(), modifier.price());
        }
    }
}
