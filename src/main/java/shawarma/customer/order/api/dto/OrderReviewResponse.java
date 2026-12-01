package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import shawarma.customer.order.domain.OrderReview;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record OrderReviewResponse(
        @Schema(minimum = "1", maximum = "5") int rating,
        @Schema(nullable = true, maxLength = OrderReview.MAX_COMMENT_CODE_POINTS) String comment,
        @JsonProperty("created_at") Instant createdAt) {

    public static OrderReviewResponse from(OrderReview review) {
        return review == null ? null : new OrderReviewResponse(review.rating(), review.comment(), review.createdAt());
    }
}
