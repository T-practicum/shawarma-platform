package shawarma.business.kitchen.persistence;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;

/** Блокирует заказ и изменяет только поля его жизненного цикла. */
@Repository
@RequiredArgsConstructor
public class KitchenOrderStatusRepository {

	private final JdbcClient jdbc;
	private final EntityManager entityManager;

	public Optional<Long> findPlaceId(long orderId) {
		return jdbc.sql("SELECT place_id FROM orders WHERE id = :id")
				.param("id", orderId).query(Long.class).optional();
	}

	public Optional<LockedOrder> lock(long orderId, long placeId) {
		return jdbc.sql("""
				SELECT status, ready_at FROM orders
				WHERE id = :id AND place_id = :placeId FOR UPDATE
				""")
				.param("id", orderId).param("placeId", placeId)
				.query((row, number) -> {
					var readyAt = row.getTimestamp("ready_at");
					return new LockedOrder(OrderStatus.valueOf(row.getString("status")),
							readyAt == null ? null : readyAt.toInstant());
				}).optional();
	}

	public int transition(long orderId, long placeId, OrderStatus current, OrderStatus target, Instant now) {
		return jdbc.sql("""
				UPDATE orders SET status = :target,
				cooking_started_at = CASE WHEN :target = 'COOKING' THEN :now ELSE cooking_started_at END,
				ready_at = CASE WHEN :target = 'READY' THEN :now ELSE ready_at END,
				completed_at = CASE WHEN :target = 'COMPLETED' THEN :now ELSE completed_at END
				WHERE id = :id AND place_id = :placeId AND status = :current
				""")
				.param("id", orderId).param("placeId", placeId)
				.param("current", current.name()).param("target", target.name())
				.param("now", now.atOffset(ZoneOffset.UTC)).update();
	}

	public int cancel(long orderId, long placeId, OrderStatus current, CancellationReason reason,
			String comment, Instant now) {
		return jdbc.sql("""
				UPDATE orders SET status = 'CANCELLED', cancelled_at = :now,
				cancellation_reason = :reason, cancellation_comment = :comment
				WHERE id = :id AND place_id = :placeId AND status = :current
				""")
				.param("id", orderId).param("placeId", placeId).param("current", current.name())
				.param("reason", reason.name()).param("comment", comment)
				.param("now", now.atOffset(ZoneOffset.UTC)).update();
	}

	/** Только после блокировки своего заказа. getReference не читает БД; refresh читает один раз. */
	public KitchenOrderEntity reloadLockedOrder(long orderId) {
		var order = entityManager.getReference(KitchenOrderEntity.class, orderId);
		entityManager.refresh(order);
		return order;
	}

	public record LockedOrder(OrderStatus status, Instant readyAt) {
	}
}
