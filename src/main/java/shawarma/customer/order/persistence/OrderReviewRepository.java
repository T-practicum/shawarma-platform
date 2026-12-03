package shawarma.customer.order.persistence;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.customer.order.domain.OrderReview;

@Repository
@RequiredArgsConstructor
public class OrderReviewRepository {

    private static final RowMapper<OrderReview> REVIEW_MAPPER = (row, _) -> readReview(row);

    private final JdbcClient jdbc;

    public Optional<OrderReview> insert(CustomerOrderEntity order, int rating, String comment, Instant createdAt) {
        return jdbc.sql("""
                INSERT INTO reviews (order_id, user_id, place_id, rating, comment, created_at)
                VALUES (:orderId, :userId, :placeId, :rating, :comment, :createdAt)
                ON CONFLICT ON CONSTRAINT uq_reviews_order_id DO NOTHING
                RETURNING rating, comment, created_at AS review_created_at
                """)
                .param("orderId", order.getId())
                .param("userId", order.getUserId())
                .param("placeId", order.getPlaceId())
                .param("rating", rating)
                .param("comment", comment, Types.VARCHAR)
                .param("createdAt", createdAt.atOffset(ZoneOffset.UTC))
                .query(REVIEW_MAPPER)
                .optional();
    }

    public Optional<OrderReview> findByOrderIdAndUserId(long orderId, long userId) {
        return jdbc.sql("""
                SELECT rating, comment, created_at AS review_created_at
                FROM reviews
                WHERE order_id = :orderId AND user_id = :userId
                """)
                .param("orderId", orderId)
                .param("userId", userId)
                .query(REVIEW_MAPPER)
                .optional();
    }

    public List<PlaceReviewRow> findForPlace(long placeId, OffsetDateTime beforeTime, long beforeId, int limit) {
        return jdbc.sql("""
                SELECT r.id, r.rating, r.comment, r.created_at AS review_created_at
                FROM reviews r
                JOIN orders o ON o.id = r.order_id
                WHERE o.place_id = :placeId
                  AND (CAST(:beforeTime AS timestamptz) IS NULL OR (r.created_at, r.id) < (:beforeTime, :beforeId))
                ORDER BY r.created_at DESC, r.id DESC
                LIMIT :limit
                """)
                .param("placeId", placeId)
                .param("beforeTime", beforeTime, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("beforeId", beforeId)
                .param("limit", limit)
                .query((row, _) -> new PlaceReviewRow(row.getLong("id"), readReview(row)))
                .list();
    }

    public List<CompletedOrderRow> findCompleted(long userId, OffsetDateTime beforeTime, long beforeId, int limit) {
        return jdbc.sql("""
                SELECT o.id, o.place_id, o.total_amount, o.created_at, o.completed_at,
                       r.rating, r.comment, r.created_at AS review_created_at
                FROM orders o
                LEFT JOIN reviews r ON r.order_id = o.id AND r.user_id = o.user_id
                WHERE o.user_id = :userId AND o.status = 'COMPLETED'
                  AND (CAST(:beforeTime AS timestamptz) IS NULL OR (o.created_at, o.id) < (:beforeTime, :beforeId))
                ORDER BY o.created_at DESC, o.id DESC
                LIMIT :limit
                """)
                .param("userId", userId)
                .param("beforeTime", beforeTime, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("beforeId", beforeId)
                .param("limit", limit)
                .query((row, _) -> {
                    var completedAt = row.getObject("completed_at", OffsetDateTime.class);
                    return new CompletedOrderRow(
                            row.getLong("id"),
                            row.getLong("place_id"),
                            row.getBigDecimal("total_amount"),
                            row.getObject("created_at", OffsetDateTime.class).toInstant(),
                            completedAt == null ? null : completedAt.toInstant(),
                            readReview(row));
                })
                .list();
    }

    private static OrderReview readReview(ResultSet row) throws SQLException {
        var createdAt = row.getObject("review_created_at", OffsetDateTime.class);
        return createdAt == null
                ? null
                : new OrderReview(row.getInt("rating"), row.getString("comment"), createdAt.toInstant());
    }

    public record PlaceReviewRow(long id, OrderReview review) {}

    public record CompletedOrderRow(
            long orderId,
            long placeId,
            BigDecimal totalAmount,
            Instant createdAt,
            Instant completedAt,
            OrderReview review) {}
}
