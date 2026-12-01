package shawarma.business.review.domain;

import java.time.OffsetDateTime;

public record PlaceReview(long id, long orderId, int rating, String comment, OffsetDateTime createdAt) {
}
