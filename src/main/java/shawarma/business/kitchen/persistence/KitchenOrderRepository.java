package shawarma.business.kitchen.persistence;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;
import shawarma.shared.order.OrderType;

@Repository
@RequiredArgsConstructor
public class KitchenOrderRepository {

    private static final String PLACE_ID_PARAM = "placeId";

    private static final String ORDER_COLUMNS = """
			id, place_id, created_at, cooking_started_at, ready_at, completed_at, cancelled_at,
			cancellation_reason, cancellation_comment, status, order_type, customer_name, total_amount
			""";

    private static final RowMapper<OrderRow> ORDER_ROW_MAPPER = (row, _) -> {
        String cancellationReason = row.getString("cancellation_reason");
        return new OrderRow(
                row.getLong("id"),
                row.getLong("place_id"),
                instant(row, "created_at"),
                instant(row, "cooking_started_at"),
                instant(row, "ready_at"),
                instant(row, "completed_at"),
                instant(row, "cancelled_at"),
                cancellationReason == null ? null : CancellationReason.valueOf(cancellationReason),
                row.getString("cancellation_comment"),
                OrderStatus.valueOf(row.getString("status")),
                OrderType.valueOf(row.getString("order_type")),
                row.getString("customer_name"),
                row.getBigDecimal("total_amount"));
    };

    private final JdbcClient jdbc;
    private final ZoneId placeZoneId;

    public List<OrderRow> findActiveByPlaceId(long placeId) {
        return jdbc.sql("SELECT " + ORDER_COLUMNS + """
				FROM orders
				WHERE place_id = :placeId AND status IN ('ACCEPTED', 'COOKING', 'READY')
				ORDER BY created_at, id
				""")
                .param(PLACE_ID_PARAM, placeId)
                .query(ORDER_ROW_MAPPER)
                .list();
    }

    public List<OrderRow> findByPlaceIdAndStatus(long placeId, OrderStatus status) {
        return jdbc.sql("SELECT " + ORDER_COLUMNS + """
				FROM orders
				WHERE place_id = :placeId AND status = :status
				ORDER BY created_at, id
				""")
                .param(PLACE_ID_PARAM, placeId)
                .param("status", status.name())
                .query(ORDER_ROW_MAPPER)
                .list();
    }

    public Optional<OrderRow> findByIdAndPlaceId(long id, long placeId) {
        return jdbc.sql("SELECT " + ORDER_COLUMNS + "FROM orders WHERE id = :id AND place_id = :placeId")
                .param("id", id)
                .param(PLACE_ID_PARAM, placeId)
                .query(ORDER_ROW_MAPPER)
                .optional();
    }

    public Optional<Long> findPlaceId(long id) {
        return jdbc.sql("SELECT place_id FROM orders WHERE id = :id")
                .param("id", id)
                .query(Long.class)
                .optional();
    }

    public Optional<LockedOrder> lock(long orderId, long placeId) {
        return jdbc.sql("""
				SELECT status, ready_at FROM orders
				WHERE id = :id AND place_id = :placeId FOR UPDATE
				""")
                .param("id", orderId)
                .param(PLACE_ID_PARAM, placeId)
                .query((row, number) ->
                        new LockedOrder(OrderStatus.valueOf(row.getString("status")), instant(row, "ready_at")))
                .optional();
    }

    public Optional<OrderRow> transition(
            long orderId, long placeId, OrderStatus current, OrderStatus target, Instant now) {
        return jdbc.sql("""
				UPDATE orders SET status = :target,
				cooking_started_at = CASE WHEN :target = 'COOKING' THEN :now ELSE cooking_started_at END,
				ready_at = CASE WHEN :target = 'READY' THEN :now ELSE ready_at END,
				completed_at = CASE WHEN :target = 'COMPLETED' THEN :now ELSE completed_at END
				WHERE id = :id AND place_id = :placeId AND status = :current
				RETURNING
				""" + ORDER_COLUMNS)
                .param("id", orderId)
                .param(PLACE_ID_PARAM, placeId)
                .param("current", current.name())
                .param("target", target.name())
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query(ORDER_ROW_MAPPER)
                .optional();
    }

    public Optional<OrderRow> cancel(
            long orderId, long placeId, OrderStatus current, CancellationReason reason, String comment, Instant now) {
        return jdbc.sql("""
				UPDATE orders SET status = 'CANCELLED', cancelled_at = :now,
				cancellation_reason = :reason, cancellation_comment = :comment,
				no_show_date = CASE WHEN :reason = 'CLIENT_NO_SHOW'
				    THEN CAST(ready_at AT TIME ZONE :zone AS date) END
				WHERE id = :id AND place_id = :placeId AND status = :current
				RETURNING
				""" + ORDER_COLUMNS)
                .param("id", orderId)
                .param(PLACE_ID_PARAM, placeId)
                .param("current", current.name())
                .param("reason", reason.name())
                .param("zone", placeZoneId.getId())
                .param("comment", comment, Types.VARCHAR)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query(ORDER_ROW_MAPPER)
                .optional();
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    public record OrderRow(
            long id,
            long placeId,
            Instant createdAt,
            Instant cookingStartedAt,
            Instant readyAt,
            Instant completedAt,
            Instant cancelledAt,
            CancellationReason cancellationReason,
            String cancellationComment,
            OrderStatus status,
            OrderType orderType,
            String customerName,
            BigDecimal totalAmount) {}

    public record LockedOrder(OrderStatus status, Instant readyAt) {}
}
