package shawarma.customer.cart.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.shared.menu.ModifierType;
import tools.jackson.databind.ObjectMapper;

@Repository
@RequiredArgsConstructor
public class CartRepository {

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public Optional<CartRow> findCart(long userId, boolean lock) {
        String sql = """
                SELECT id, user_id, place_id, updated_at
                FROM carts
                WHERE user_id = :userId
                """;

        if (lock) {
            sql += " FOR UPDATE";
        }

        return jdbc.sql(sql)
                .param("userId", userId)
                .query((result, rowNumber) -> new CartRow(
                        result.getLong("id"),
                        result.getLong("user_id"),
                        result.getLong("place_id"),
                        result.getObject(
                                "updated_at",
                                OffsetDateTime.class).toInstant()))
                .optional();
    }

    public List<ItemRow> findItems(long cartId) {
        return jdbc.sql("""
                SELECT id, menu_item_id, quantity, selected_modifiers
                FROM cart_items
                WHERE cart_id = :cartId
                ORDER BY id
                """)
                .param("cartId", cartId)
                .query((result, rowNumber) -> new ItemRow(
                        result.getLong("id"),
                        result.getLong("menu_item_id"),
                        result.getInt("quantity"),
                        readModifiers(result.getString("selected_modifiers"))))
                .list();
    }

    public long createCart(long userId, long placeId, Instant now) {
        return jdbc.sql("""
                INSERT INTO carts (user_id, place_id, updated_at)
                VALUES (:userId, :placeId, :now)
                RETURNING id
                """)
                .param("userId", userId)
                .param("placeId", placeId)
                .param("now", utc(now))
                .query(Long.class)
                .single();
    }

    public void addItem(
            long cartId,
            long menuItemId,
            int quantity,
            List<SavedModifier> modifiers) {

        jdbc.sql("""
                INSERT INTO cart_items (
                    cart_id,
                    menu_item_id,
                    quantity,
                    selected_modifiers
                )
                VALUES (
                    :cartId,
                    :menuItemId,
                    :quantity,
                    CAST(:modifiers AS jsonb)
                )
                """)
                .param("cartId", cartId)
                .param("menuItemId", menuItemId)
                .param("quantity", quantity)
                .param("modifiers", json.writeValueAsString(modifiers))
                .update();
    }

    public void updateQuantity(long cartId, long itemId, int quantity) {
        jdbc.sql("""
                UPDATE cart_items
                SET quantity = :quantity
                WHERE cart_id = :cartId AND id = :itemId
                """)
                .param("cartId", cartId)
                .param("itemId", itemId)
                .param("quantity", quantity)
                .update();
    }

    public void deleteItem(long cartId, long itemId) {
        jdbc.sql("""
                DELETE FROM cart_items
                WHERE cart_id = :cartId AND id = :itemId
                """)
                .param("cartId", cartId)
                .param("itemId", itemId)
                .update();
    }

    public void touch(long cartId, Instant now) {
        jdbc.sql("""
                UPDATE carts
                SET updated_at = :now
                WHERE id = :cartId
                """)
                .param("cartId", cartId)
                .param("now", utc(now))
                .update();
    }

    public void deleteCart(long userId) {
        jdbc.sql("""
                DELETE FROM carts
                WHERE user_id = :userId
                """)
                .param("userId", userId)
                .update();
    }

    private List<SavedModifier> readModifiers(String value) {
        if (value == null) {
            return List.of();
        }

        var modifiers = json.readValue(value, SavedModifier[].class);

        return modifiers == null
                ? List.of()
                : List.copyOf(Arrays.asList(modifiers));
    }

    private OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    public record CartRow(
            long id,
            long userId,
            long placeId,
            Instant updatedAt) {
    }

    public record ItemRow(
            long id,
            long menuItemId,
            int quantity,
            List<SavedModifier> modifiers) {
    }

    public record SavedModifier(
            @JsonProperty("modifier_id") long modifierId,
            ModifierType type,
            String name,
            BigDecimal price) {
    }
}