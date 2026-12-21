package shawarma.business.kitchen.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;

@Repository
@RequiredArgsConstructor
public class OrderStatusEventRepository {

    private final JdbcClient jdbc;

    public record State(long orderId, long userId, OrderStatus status, CancellationReason reason) {}

    public List<State> statuses(Set<Long> orderIds) {
        return jdbc.sql("SELECT id, user_id, status, cancellation_reason FROM orders WHERE id IN (:ids)")
                .param("ids", orderIds)
                .query((row, index) -> {
                    String reason = row.getString("cancellation_reason");
                    return new State(
                            row.getLong("id"),
                            row.getLong("user_id"),
                            OrderStatus.valueOf(row.getString("status")),
                            reason == null ? null : CancellationReason.valueOf(reason));
                })
                .list();
    }

    public void append(long orderId, OrderStatus status, Instant occurredAt, CancellationReason reason) {
        // Блокировка счётчика удерживается до коммита перехода.
        jdbc.sql("""
                WITH position AS (
                    UPDATE order_status_event_cursor SET last_event_id = last_event_id + 1
                    WHERE id = 1 RETURNING last_event_id
                )
                INSERT INTO order_status_events (event_id, order_id, status, occurred_at, cancellation_reason)
                SELECT (SELECT last_event_id FROM position), :orderId, :status, :occurredAt, :reason
                """)
                .param("orderId", orderId)
                .param("status", status.name())
                .param("occurredAt", occurredAt.atOffset(ZoneOffset.UTC))
                .param("reason", reason == null ? null : reason.name())
                .update();
    }

    public Optional<Position> latestPosition() {
        return jdbc.sql("SELECT event_id, event_uuid FROM order_status_events ORDER BY event_id DESC LIMIT 1")
                .query((row, index) -> position(row))
                .optional();
    }

    public Optional<Position> findPosition(long number) {
        return jdbc.sql("SELECT event_id, event_uuid FROM order_status_events WHERE event_id = :position")
                .param("position", number)
                .query((row, index) -> position(row))
                .optional();
    }

    public List<Event> findAfter(long cursor, int limit) {
        return jdbc.sql("""
                SELECT event_id, event_uuid, order_id, status, occurred_at, cancellation_reason
                FROM order_status_events WHERE event_id > :cursor
                ORDER BY event_id LIMIT :limit
                """)
                .param("cursor", cursor)
                .param("limit", limit)
                .query((row, index) -> {
                    String reason = row.getString("cancellation_reason");
                    return new Event(
                            position(row),
                            row.getLong("order_id"),
                            OrderStatus.valueOf(row.getString("status")),
                            row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                            reason == null ? null : CancellationReason.valueOf(reason));
                })
                .list();
    }

    private static Position position(ResultSet row) throws SQLException {
        return new Position(row.getLong("event_id"), row.getObject("event_uuid", UUID.class));
    }

    public record Position(long number, UUID identity) {}

    public record Event(
            Position position, long orderId, OrderStatus status, Instant occurredAt, CancellationReason reason) {}
}
