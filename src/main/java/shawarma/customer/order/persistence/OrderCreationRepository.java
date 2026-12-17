package shawarma.customer.order.persistence;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.customer.order.domain.OrderLimits;
import shawarma.shared.order.OrderItemSnapshot;
import shawarma.shared.order.OrderStatus;
import tools.jackson.databind.ObjectMapper;

@Repository
@RequiredArgsConstructor
public class OrderCreationRepository {

    private static final List<String> ACTIVE_STATUSES =
            OrderStatus.ACTIVE.stream().map(OrderStatus::name).toList();

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public OrderLimits loadLimits(long userId, Instant activeAfter) {
        // Суммируем заказы и позиции отдельно, чтобы не умножать сумму заказа на число строк.
        // Повторная отмена за тот же визит не продлевает ограничение.
        return jdbc.sql("""
                WITH active AS (
                    SELECT id, total_amount + discount_amount AS subtotal
                    FROM orders
                    WHERE user_id = :userId AND status IN (:activeStatuses) AND created_at > :activeAfter
                ), no_shows AS (
                    SELECT min(cancelled_at) AS first_cancellation
                    FROM orders
                    WHERE user_id = :userId AND no_show_date IS NOT NULL
                    GROUP BY place_id, no_show_date
                    ORDER BY first_cancellation DESC
                    LIMIT 2
                )
                SELECT EXISTS (SELECT 1 FROM orders WHERE user_id = :userId AND status = 'COMPLETED') AS has_completed,
                       (SELECT count(*) FROM active) AS active_orders,
                       (SELECT coalesce(sum(quantity), 0) FROM order_items WHERE order_id IN (SELECT id FROM active)) AS quantity,
                       (SELECT coalesce(sum(subtotal), 0) FROM active) AS amount,
                       (SELECT max(created_at) FROM orders WHERE user_id = :userId) AS last_order,
                       max(first_cancellation) AS last_no_show,
                       CASE WHEN count(*) = 2 THEN min(first_cancellation) END AS previous_no_show
                FROM no_shows
                """)
                .param("userId", userId)
                .param("activeStatuses", ACTIVE_STATUSES)
                .param("activeAfter", activeAfter.atOffset(ZoneOffset.UTC))
                .query((row, index) -> new OrderLimits(
                        row.getBoolean("has_completed"),
                        row.getLong("active_orders"),
                        row.getLong("quantity"),
                        row.getBigDecimal("amount"),
                        instant(row.getObject("last_order", OffsetDateTime.class)),
                        instant(row.getObject("last_no_show", OffsetDateTime.class)),
                        instant(row.getObject("previous_no_show", OffsetDateTime.class))))
                .single();
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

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
