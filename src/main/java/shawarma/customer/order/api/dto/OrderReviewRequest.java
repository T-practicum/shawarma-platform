package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import shawarma.customer.order.domain.OrderReview;

@Getter
public class OrderReviewRequest {

    @NotNull
    @Schema(implementation = Integer.class, minimum = "1", maximum = "5")
    private Integer rating;

    @Schema(implementation = String.class, nullable = true, maxLength = OrderReview.MAX_COMMENT_CODE_POINTS)
    private String comment;

    @JsonSetter("rating")
    public void setRating(Object value) {
        if (!(value instanceof Integer number)) {
            throw new IllegalArgumentException("rating должен быть целым JSON-числом");
        }
        rating = number;
    }

    @JsonSetter("comment")
    public void setComment(Object value) {
        if (value != null && !(value instanceof String)) {
            throw new IllegalArgumentException("comment должен быть строкой или null");
        }
        comment = (String) value;
    }
}
