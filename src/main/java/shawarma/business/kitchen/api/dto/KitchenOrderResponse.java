package shawarma.business.kitchen.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import shawarma.business.kitchen.application.KitchenOrderView;
import shawarma.shared.menu.ModifierType;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.ModifierSnapshot;
import shawarma.shared.order.OrderItemSnapshot;
import shawarma.shared.order.OrderStatus;
import shawarma.shared.order.OrderType;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record KitchenOrderResponse(
        @JsonProperty("order_id") long orderId,
        @JsonProperty("place_id") long placeId,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("cooking_started_at") Instant cookingStartedAt,
        @JsonProperty("ready_at") Instant readyAt,
        @JsonProperty("completed_at") Instant completedAt,
        @JsonProperty("cancelled_at") Instant cancelledAt,
        @JsonProperty("cancellation_reason") CancellationReason cancellationReason,
        @JsonProperty("cancellation_comment") String cancellationComment,
        OrderStatus status,
        @JsonProperty("order_type") OrderType orderType,
        @JsonProperty("customer_name") String customerName,
        @JsonProperty("total_amount") BigDecimal totalAmount,
        List<ItemResponse> items) {

    public KitchenOrderResponse {
        items = List.copyOf(items);
    }

    public static KitchenOrderResponse from(KitchenOrderView order) {
        return new KitchenOrderResponse(
                order.orderId(),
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

        private static ItemResponse from(OrderItemSnapshot item) {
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

        private static ModifierResponse from(ModifierSnapshot modifier) {
            return new ModifierResponse(modifier.type(), modifier.name(), modifier.price());
        }
    }
}
