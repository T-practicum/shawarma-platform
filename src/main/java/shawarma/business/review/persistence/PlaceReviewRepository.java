package shawarma.business.review.persistence;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.business.review.domain.PlaceReview;

@Repository
@RequiredArgsConstructor
public class PlaceReviewRepository {

    private final JdbcClient jdbc;

    public List<PlaceReview> findPage(long placeId, OffsetDateTime beforeTime, long beforeId, int limit) {
        return jdbc.sql("""
				SELECT r.id, r.order_id, r.rating, r.comment, r.created_at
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
                .query((row, rowNumber) -> new PlaceReview(
                        row.getLong("id"),
                        row.getLong("order_id"),
                        row.getInt("rating"),
                        row.getString("comment"),
                        row.getObject("created_at", OffsetDateTime.class)))
                .list();
    }
}
