package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import shawarma.customer.order.application.CustomerPlaceReviewService.Page;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CustomerPlaceReviewsResponse(
        List<OrderReviewResponse> items,
        @JsonProperty("next_cursor") String nextCursor) {

    public CustomerPlaceReviewsResponse {
        items = List.copyOf(items);
    }

    public static CustomerPlaceReviewsResponse from(Page page) {
        return new CustomerPlaceReviewsResponse(
                page.items().stream().map(OrderReviewResponse::from).toList(), page.nextCursor());
    }
}
