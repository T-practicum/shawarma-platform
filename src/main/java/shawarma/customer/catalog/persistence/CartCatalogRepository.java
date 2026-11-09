package shawarma.customer.catalog.persistence;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.shared.menu.ModifierType;

@Repository
@RequiredArgsConstructor
public class CartCatalogRepository {

    private final JdbcClient jdbc;

    public Optional<Long> findPlaceId(long menuItemId) {
        return jdbc.sql("""
                SELECT place_id
                FROM menu_items
                WHERE id = :menuItemId
                """)
                .param("menuItemId", menuItemId)
                .query(Long.class)
                .optional();
    }

    public List<DishRow> findDishes(long placeId, boolean lock) {
        String sql = """
                SELECT id, name, base_price, is_available, is_archived
                FROM menu_items
                WHERE place_id = :placeId
                ORDER BY id
                """;

        if (lock) {
            sql += " FOR SHARE";
        }

        return jdbc.sql(sql)
                .param("placeId", placeId)
                .query((result, rowNumber) -> new DishRow(
                        result.getLong("id"),
                        result.getString("name"),
                        result.getBigDecimal("base_price"),
                        result.getBoolean("is_available"),
                        result.getBoolean("is_archived")))
                .list();
    }

    public List<ModifierRow> findModifiers(long placeId, boolean lock) {
        String sql = """
                SELECT m.id,
                       m.menu_item_id,
                       m.name,
                       m.price,
                       m.type,
                       m.is_available
                FROM modifiers m
                JOIN menu_items item ON item.id = m.menu_item_id
                WHERE item.place_id = :placeId
                ORDER BY m.id
                """;

        if (lock) {
            sql += " FOR SHARE OF m";
        }

        return jdbc.sql(sql)
                .param("placeId", placeId)
                .query((result, rowNumber) -> new ModifierRow(
                        result.getLong("id"),
                        result.getLong("menu_item_id"),
                        result.getString("name"),
                        result.getBigDecimal("price"),
                        ModifierType.valueOf(result.getString("type")),
                        result.getBoolean("is_available")))
                .list();
    }

    public record DishRow(
            long id,
            String name,
            BigDecimal price,
            boolean available,
            boolean archived) {
    }

    public record ModifierRow(
            long id,
            long menuItemId,
            String name,
            BigDecimal price,
            ModifierType type,
            boolean available) {
    }
}