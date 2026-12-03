package shawarma.customer.catalog.persistence;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.shared.media.PhotoView;
import shawarma.shared.menu.MenuCategory;
import shawarma.shared.menu.ModifierType;

@Repository
@RequiredArgsConstructor
public class CatalogRepository {

    private final JdbcClient jdbc;

    public boolean placeExists(long placeId) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1
                    FROM places
                    WHERE id = :placeId
                )
                """).param("placeId", placeId).query(Boolean.class).single();
    }

    public List<CatalogMenuItem> findMenuItems(long placeId) {
        return jdbc.sql("""
                SELECT item.id, item.name, item.description, item.base_price, item.category, item.is_available,
                       asset.id AS photo_id, asset.width, asset.height
                FROM menu_items item
                LEFT JOIN media_assets asset ON asset.id = item.photo_id AND asset.status = 'READY'
                WHERE item.place_id = :placeId AND item.is_archived = false
                ORDER BY item.id
                """)
                .param("placeId", placeId)
                .query((result, rowNumber) -> new CatalogMenuItem(
                        result.getLong("id"),
                        result.getString("name"),
                        result.getString("description"),
                        result.getBigDecimal("base_price"),
                        MenuCategory.valueOf(result.getString("category")),
                        result.getBoolean("is_available"),
                        PhotoView.from(
                                result.getObject("photo_id", UUID.class),
                                result.getInt("width"),
                                result.getInt("height"))))
                .list();
    }

    public List<CatalogModifier> findModifiers(long placeId) {
        return jdbc.sql("""
                SELECT m.id,
                       m.menu_item_id,
                       m.name,
                       m.price,
                       m.type,
                       m.is_available
                FROM modifiers m
                JOIN menu_items item ON item.id = m.menu_item_id
                WHERE item.place_id = :placeId
                  AND item.is_archived = false
                ORDER BY m.menu_item_id, m.id
                """)
                .param("placeId", placeId)
                .query((result, rowNumber) -> new CatalogModifier(
                        result.getLong("id"),
                        result.getLong("menu_item_id"),
                        result.getString("name"),
                        result.getBigDecimal("price"),
                        ModifierType.valueOf(result.getString("type")),
                        result.getBoolean("is_available")))
                .list();
    }
}
