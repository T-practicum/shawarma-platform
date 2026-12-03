package shawarma.customer.media.persistence;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PublishedPhotoRepository {

    private final JdbcClient jdbc;

    public Optional<PublishedPhoto> find(UUID id) {
        return jdbc.sql("""
                SELECT asset.object_key, asset.content_type, asset.size_bytes FROM media_assets asset
                WHERE asset.id = :id AND asset.status = 'READY'
                  AND (
                    EXISTS (SELECT 1 FROM places WHERE id = asset.place_id AND photo_id = asset.id)
                    OR EXISTS (
                        SELECT 1 FROM menu_items
                        WHERE id = asset.menu_item_id AND photo_id = asset.id AND NOT is_archived
                    )
                  )
                """)
                .param("id", id)
                .query((row, index) -> new PublishedPhoto(
                        row.getString("object_key"), row.getString("content_type"), row.getLong("size_bytes")))
                .optional();
    }

    public record PublishedPhoto(String objectKey, String contentType, long sizeBytes) {}
}
