package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import shawarma.customer.order.application.OrderQueryService.CompletedOrders;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CompletedOrdersResponse(List<Item> items,
                                      @JsonProperty("next_cursor") @Schema(nullable = true) String nextCursor) {

    public static CompletedOrdersResponse from(CompletedOrders page) {
        return new CompletedOrdersResponse(page.items().stream()
                .map(order -> new Item(order.orderId(), order.placeId(), order.totalAmount(), order.createdAt(),
                        order.completedAt(), OrderReviewResponse.from(order.review())))
                .toList(), page.nextCursor());
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Item(@JsonProperty("order_id") long orderId,
                       @JsonProperty("place_id") long placeId,
                       @JsonProperty("total_amount") BigDecimal totalAmount,
                       @JsonProperty("created_at") Instant createdAt,
                       @JsonProperty("completed_at") @Schema(nullable = true) Instant completedAt,
                       @Schema(nullable = true) OrderReviewResponse review) {
    }
}
