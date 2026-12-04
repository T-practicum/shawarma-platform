package shawarma.customer.order.domain;

import java.time.Instant;

public record OrderReview(int rating, String comment, Instant createdAt) {

    public static final int MAX_COMMENT_CODE_POINTS = 500;
}
