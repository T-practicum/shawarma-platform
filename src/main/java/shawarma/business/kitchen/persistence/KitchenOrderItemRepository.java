package shawarma.business.kitchen.persistence;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.shared.order.ModifierSnapshot;
import shawarma.shared.order.OrderItemSnapshot;
import tools.jackson.databind.ObjectMapper;

@Repository
@RequiredArgsConstructor
public class KitchenOrderItemRepository {

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public List<OrderItemRow> findAllByPlaceIdAndOrderIds(long placeId, List<Long> orderIds) {
        if (orderIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
				SELECT item.order_id, item.menu_item_id, item.dish_name, item.base_price,
				       item.quantity, item.subtotal, item.modifiers_snapshot
				FROM order_items item JOIN orders ON orders.id = item.order_id
				WHERE orders.place_id = :placeId AND item.order_id IN (:orderIds)
				ORDER BY item.order_id, item.id
				""")
                .param("placeId", placeId)
                .param("orderIds", orderIds)
                .query((row, number) -> new OrderItemRow(
                        row.getLong("order_id"),
                        new OrderItemSnapshot(
                                row.getObject("menu_item_id", Long.class),
                                row.getString("dish_name"),
                                row.getBigDecimal("base_price"),
                                row.getInt("quantity"),
                                row.getBigDecimal("subtotal"),
                                readModifiers(row.getString("modifiers_snapshot")))))
                .list();
    }

    @SuppressWarnings("PMD.ReturnEmptyCollectionRatherThanNull") // Снимок по контракту различает null и [].
    private List<ModifierSnapshot> readModifiers(String value) {
        if (value == null) {
            return null;
        }
        var modifiers = json.readValue(value, ModifierSnapshot[].class);
        return modifiers == null ? null : List.of(modifiers);
    }

    public record OrderItemRow(long orderId, OrderItemSnapshot snapshot) {}
}
