package shawarma.business.media.persistence;

import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
public class PhotoRepository {

    private static final int EXPECTED_TARGET_ROWS = 1;

    private static final String PLACE_ID_PARAM = "placeId";
    private static final String ITEM_ID_PARAM = "itemId";
    private static final String NOW_PARAM = "now";

    private static final String AND_UNREFERENCED = """
            AND NOT EXISTS (SELECT 1 FROM places WHERE id = asset.place_id AND photo_id = asset.id)
            AND NOT EXISTS (SELECT 1 FROM menu_items WHERE id = asset.menu_item_id AND photo_id = asset.id)
            """;

    private final JdbcClient jdbc;

    public boolean targetExists(long placeId, Long itemId) {
        if (itemId == null) {
            return jdbc.sql("SELECT id FROM places WHERE id = :placeId")
                    .param(PLACE_ID_PARAM, placeId)
                    .query(Long.class)
                    .optional()
                    .isPresent();
        }
        return jdbc.sql("SELECT id FROM menu_items WHERE place_id = :placeId AND id = :itemId")
                .param(PLACE_ID_PARAM, placeId)
                .param(ITEM_ID_PARAM, itemId)
                .query(Long.class)
                .optional()
                .isPresent();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Target> lockTarget(long placeId, Long itemId) {
        if (itemId == null) {
            return jdbc.sql("SELECT photo_id FROM places WHERE id = :placeId FOR NO KEY UPDATE")
                    .param(PLACE_ID_PARAM, placeId)
                    .query((row, index) -> new Target(row.getObject("photo_id", UUID.class)))
                    .optional();
        }
        return jdbc.sql("SELECT photo_id FROM menu_items WHERE place_id = :placeId AND id = :itemId FOR NO KEY UPDATE")
                .param(PLACE_ID_PARAM, placeId)
                .param(ITEM_ID_PARAM, itemId)
                .query((row, index) -> new Target(row.getObject("photo_id", UUID.class)))
                .optional();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void reserve(
            UUID photoId,
            long placeId,
            Long itemId,
            long employeeId,
            String objectKey,
            String mediaType,
            long size,
            int width,
            int height,
            Instant now) {
        jdbc.sql("""
                INSERT INTO media_assets (id, place_id, menu_item_id, uploaded_by_employee_id, object_key, content_type,
                                          size_bytes, width, height, status, created_at, updated_at)
                VALUES (:id, :placeId, :itemId, :employeeId, :objectKey, :mediaType,
                        :size, :width, :height, 'PENDING', :now, :now)
                """)
                .param("id", photoId)
                .param(PLACE_ID_PARAM, placeId)
                .param(ITEM_ID_PARAM, itemId, Types.BIGINT)
                .param("employeeId", employeeId)
                .param("objectKey", objectKey)
                .param("mediaType", mediaType)
                .param("size", size)
                .param("width", width)
                .param("height", height)
                .param(NOW_PARAM, now.atOffset(ZoneOffset.UTC))
                .update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markReady(UUID photoId, long placeId, Long itemId, Instant now) {
        return jdbc.sql("""
                UPDATE media_assets SET status = 'READY', updated_at = :now
                WHERE id = :id AND place_id = :placeId AND menu_item_id IS NOT DISTINCT FROM :itemId
                  AND status = 'PENDING'
                """)
                        .param("id", photoId)
                        .param(PLACE_ID_PARAM, placeId)
                        .param(ITEM_ID_PARAM, itemId, Types.BIGINT)
                        .param(NOW_PARAM, now.atOffset(ZoneOffset.UTC))
                        .update()
                == 1;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void setTargetPhoto(long placeId, Long itemId, UUID photoId) {
        int updated;
        if (itemId == null) {
            updated = jdbc.sql("UPDATE places SET photo_id = :photoId WHERE id = :placeId")
                    .param(PLACE_ID_PARAM, placeId)
                    .param("photoId", photoId, Types.OTHER)
                    .update();
        } else {
            updated = jdbc.sql("UPDATE menu_items SET photo_id = :photoId WHERE place_id = :placeId AND id = :itemId")
                    .param(PLACE_ID_PARAM, placeId)
                    .param(ITEM_ID_PARAM, itemId)
                    .param("photoId", photoId, Types.OTHER)
                    .update();
        }
        if (updated != EXPECTED_TARGET_ROWS) {
            throw new IllegalStateException("Карточка для фотографии не найдена");
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markForDeletion(UUID photoId, Instant now) {
        return jdbc.sql("""
                UPDATE media_assets asset SET status = 'DELETE_PENDING', updated_at = :now
                WHERE id = :id AND status IN ('PENDING', 'READY')
                """ + AND_UNREFERENCED)
                        .param("id", photoId)
                        .param(NOW_PARAM, now.atOffset(ZoneOffset.UTC))
                        .update()
                == 1;
    }

    public void expirePending(Instant cutoff, Instant now, int limit) {
        jdbc.sql("""
                WITH expired AS (
                    SELECT asset.id FROM media_assets asset
                    WHERE status = 'PENDING' AND updated_at <= :cutoff
                """ + AND_UNREFERENCED + """
                    ORDER BY updated_at, id LIMIT :limit FOR NO KEY UPDATE OF asset SKIP LOCKED
                )
                UPDATE media_assets asset SET status = 'DELETE_PENDING', updated_at = :now
                FROM expired WHERE asset.id = expired.id
                """)
                .param("cutoff", cutoff.atOffset(ZoneOffset.UTC))
                .param(NOW_PARAM, now.atOffset(ZoneOffset.UTC))
                .param("limit", limit)
                .update();
    }

    public List<DeletionCandidate> findDeletions(Instant cutoff, int limit) {
        return jdbc.sql("""
                SELECT id, object_key FROM media_assets asset
                WHERE status = 'DELETE_PENDING' AND updated_at <= :cutoff
                """ + AND_UNREFERENCED + """
                ORDER BY updated_at, id LIMIT :limit
                """)
                .param("cutoff", cutoff.atOffset(ZoneOffset.UTC))
                .param("limit", limit)
                .query((row, index) ->
                        new DeletionCandidate(row.getObject("id", UUID.class), row.getString("object_key")))
                .list();
    }

    public void deferDeletion(UUID id, Instant now) {
        jdbc.sql("""
                UPDATE media_assets SET updated_at = :now
                WHERE id = :id AND status = 'DELETE_PENDING' AND updated_at < :now
                """)
                .param("id", id)
                .param(NOW_PARAM, now.atOffset(ZoneOffset.UTC))
                .update();
    }

    public void removeDeleted(UUID id) {
        jdbc.sql("""
                DELETE FROM media_assets asset WHERE id = :id AND status = 'DELETE_PENDING'
                """ + AND_UNREFERENCED).param("id", id).update();
    }

    public record Target(UUID photoId) {}

    public record DeletionCandidate(UUID id, String objectKey) {}
}
