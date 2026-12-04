package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import shawarma.customer.order.domain.OrderReview;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record OrderReviewResponse(
        int rating,
        String comment,
        @JsonProperty("created_at") Instant createdAt) {

    public static OrderReviewResponse from(OrderReview review) {
        return review == null ? null : new OrderReviewResponse(review.rating(), review.comment(), review.createdAt());
    }
}
