package shawarma.customer.order.persistence;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.shared.order.OrderItemSnapshot;
import tools.jackson.databind.ObjectMapper;

@Repository
@RequiredArgsConstructor
public class OrderCreationRepository {

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public long insert(
            long userId,
            String customerName,
            long placeId,
            BigDecimal totalAmount,
            BigDecimal discountAmount,
            Long promoCodeId,
            Instant createdAt,
            List<OrderItemSnapshot> items) {
        long orderId = jdbc.sql("""
                INSERT INTO orders (user_id, customer_name, place_id, total_amount, discount_amount,
                                    promo_code_id, created_at, status, order_type)
                VALUES (:userId, :customerName, :placeId, :totalAmount, :discountAmount,
                        :promoCodeId, :createdAt, 'ACCEPTED', 'PICKUP')
                RETURNING id
                """)
                .param("userId", userId)
                .param("customerName", customerName)
                .param("placeId", placeId)
                .param("totalAmount", totalAmount)
                .param("discountAmount", discountAmount)
                .param("promoCodeId", promoCodeId, Types.BIGINT)
                .param("createdAt", createdAt.atOffset(ZoneOffset.UTC))
                .query(Long.class)
                .single();

        for (var item : items) {
            insertItem(orderId, item);
        }
        return orderId;
    }

    private void insertItem(long orderId, OrderItemSnapshot item) {
        var modifiers = item.modifiersSnapshot();
        jdbc.sql("""
                INSERT INTO order_items (order_id, menu_item_id, dish_name, base_price, quantity, subtotal,
                                         modifiers_snapshot)
                VALUES (:orderId, :menuItemId, :dishName, :basePrice, :quantity, :subtotal, CAST(:modifiers AS jsonb))
                """)
                .param("orderId", orderId)
                .param("menuItemId", item.menuItemId(), Types.BIGINT)
                .param("dishName", item.dishName())
                .param("basePrice", item.basePrice())
                .param("quantity", item.quantity())
                .param("subtotal", item.subtotal())
                .param("modifiers", modifiers == null ? null : json.writeValueAsString(modifiers), Types.VARCHAR)
                .update();
    }
}
