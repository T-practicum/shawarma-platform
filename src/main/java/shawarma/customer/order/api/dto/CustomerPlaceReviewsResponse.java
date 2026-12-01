package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import shawarma.customer.order.application.CustomerPlaceReviewService.Page;

@Schema(name = "CustomerPlaceReviews")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record CustomerPlaceReviewsResponse(List<OrderReviewResponse> items,
        @JsonProperty("next_cursor") @Schema(nullable = true) String nextCursor) {

    public static CustomerPlaceReviewsResponse from(Page page) {
        return new CustomerPlaceReviewsResponse(page.items().stream().map(OrderReviewResponse::from).toList(),
                page.nextCursor());
    }
}
