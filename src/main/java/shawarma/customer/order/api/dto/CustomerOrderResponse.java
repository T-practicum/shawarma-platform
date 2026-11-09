
package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

import shawarma.customer.order.application.CustomerOrderView;
import shawarma.shared.menu.ModifierType;
import shawarma.shared.order.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Schema(name = "CustomerOrderResponse")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record CustomerOrderResponse(

        @JsonProperty("order_id")
        Long orderId,

        @JsonProperty("place_id")
        Long placeId,

        OrderStatus status,

        @JsonProperty("order_type")
        OrderType orderType,

        @JsonProperty("customer_name")
        String customerName,

        @JsonProperty("total_amount")
        BigDecimal totalAmount,

        @JsonProperty("cancellation_reason")
        @Schema(nullable = true)
        CancellationReason cancellationReason,

        @JsonProperty("cancellation_comment")
        @Schema(nullable = true)
        String cancellationComment,

        @JsonProperty("created_at")
        Instant createdAt,

        @JsonProperty("cooking_started_at")
        @Schema(nullable = true)
        Instant cookingStartedAt,

        @JsonProperty("ready_at")
        @Schema(nullable = true)
        Instant readyAt,

        @JsonProperty("completed_at")
        @Schema(nullable = true)
        Instant completedAt,

        @JsonProperty("cancelled_at")
        @Schema(nullable = true)
        Instant cancelledAt,

        List<ItemResponse> items

) {

    public static CustomerOrderResponse from(
            CustomerOrderView order
    ) {
        return new CustomerOrderResponse(
                order.orderId(),
                order.placeId(),
                order.status(),
                order.orderType(),
                order.customerName(),
                order.totalAmount(),
                order.cancellationReason(),
                order.cancellationComment(),
                order.createdAt(),
                order.cookingStartedAt(),
                order.readyAt(),
                order.completedAt(),
                order.cancelledAt(),
                order.items().stream()
                        .map(ItemResponse::from)
                        .toList()
        );
    }

    @Schema(name = "CustomerOrderItemResponse")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record ItemResponse(

            @JsonProperty("menu_item_id")
            @Schema(nullable = true)
            Long menuItemId,

            @JsonProperty("dish_name")
            String dishName,

            @JsonProperty("base_price")
            BigDecimal basePrice,

            int quantity,

            BigDecimal subtotal,

            @JsonProperty("modifiers_snapshot")
            @Schema(nullable = true)
            List<ModifierResponse> modifiersSnapshot

    ) {

        public static ItemResponse from(
                OrderItemSnapshot item
        ) {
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
                            .toList()
            );
        }
    }

    @Schema(name = "CustomerOrderModifierResponse")
    public record ModifierResponse(

            ModifierType type,

            String name,

            BigDecimal price

    ) {

        public static ModifierResponse from(
                ModifierSnapshot modifier
        ) {
            return new ModifierResponse(
                    modifier.type(),
                    modifier.name(),
                    modifier.price()
            );
        }
    }
}
