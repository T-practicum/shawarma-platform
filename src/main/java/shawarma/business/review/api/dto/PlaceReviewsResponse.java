package shawarma.business.review.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import shawarma.business.review.application.PlaceReviewService.Page;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record PlaceReviewsResponse(
        List<PlaceReviewResponse> items,
        @JsonProperty("next_cursor") String nextCursor) {

    public PlaceReviewsResponse {
        items = List.copyOf(items);
    }

    public static PlaceReviewsResponse from(Page page) {
        return new PlaceReviewsResponse(
                page.items().stream()
                        .map(review -> new PlaceReviewResponse(
                                review.orderId(),
                                review.rating(),
                                review.comment(),
                                review.createdAt().toInstant()))
                        .toList(),
                page.nextCursor());
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record PlaceReviewResponse(
            @JsonProperty("order_id") long orderId,
            int rating,
            String comment,
            @JsonProperty("created_at") Instant createdAt) {}
}
