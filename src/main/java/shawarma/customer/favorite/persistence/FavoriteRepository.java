package shawarma.customer.favorite.persistence;

import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.customer.favorite.domain.FavoritePlace;
import shawarma.shared.media.PhotoView;
import shawarma.shared.place.PlaceCoordinates;
import shawarma.shared.place.PlaceStatus;

@Repository
@RequiredArgsConstructor
public class FavoriteRepository {

    private final JdbcClient jdbc;

    public List<FavoritePlace> findByUserId(long userId) {
        return jdbc.sql("""
                SELECT p.id, p.name, p.address, p.status, p.paused_until,
                       p.opening_time, p.closing_time, p.latitude, p.longitude,
                       asset.id AS photo_id, asset.width, asset.height
                FROM favorites f
                JOIN places p ON p.id = f.place_id
                LEFT JOIN media_assets asset ON asset.id = p.photo_id AND asset.status = 'READY'
                WHERE f.user_id = :userId
                ORDER BY f.created_at DESC, f.id DESC
                """)
                .param("userId", userId)
                .query((row, rowNumber) -> {
                    var pausedUntil = row.getObject("paused_until", OffsetDateTime.class);
                    return new FavoritePlace(
                            row.getLong("id"),
                            row.getString("name"),
                            row.getString("address"),
                            PlaceStatus.valueOf(row.getString("status")),
                            pausedUntil == null ? null : pausedUntil.toInstant(),
                            row.getObject("opening_time", LocalTime.class),
                            row.getObject("closing_time", LocalTime.class),
                            PhotoView.from(
                                    row.getObject("photo_id", UUID.class), row.getInt("width"), row.getInt("height")),
                            PlaceCoordinates.ofNullable(row.getBigDecimal("latitude"), row.getBigDecimal("longitude")));
                })
                .list();
    }

    public void insert(long userId, long placeId, Instant createdAt) {
        jdbc.sql("""
                INSERT INTO favorites (user_id, place_id, created_at)
                VALUES (:userId, :placeId, :createdAt)
                ON CONFLICT ON CONSTRAINT uq_favorites_user_place DO NOTHING
                """)
                .param("userId", userId)
                .param("placeId", placeId)
                .param("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                .update();
    }

    public void delete(long userId, long placeId) {
        jdbc.sql("""
                DELETE FROM favorites
                WHERE user_id = :userId AND place_id = :placeId
                """).param("userId", userId).param("placeId", placeId).update();
    }
}
