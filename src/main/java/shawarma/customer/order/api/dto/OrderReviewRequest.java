package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import shawarma.customer.order.domain.OrderReview;

@Getter
public class OrderReviewRequest {

    @NotNull
    private Integer rating;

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
