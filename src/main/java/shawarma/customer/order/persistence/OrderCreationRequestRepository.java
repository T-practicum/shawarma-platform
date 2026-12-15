package shawarma.customer.order.persistence;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class OrderCreationRequestRepository {

    private static final String USER_ID = "userId";
    private static final String KEY = "key";

    private final JdbcClient jdbc;

    public Optional<Result> find(long userId, UUID key) {
        return jdbc.sql("""
                SELECT request_hash, order_id
                FROM order_creation_requests
                WHERE user_id = :userId AND idempotency_key = :key
                """)
                .param(USER_ID, userId)
                .param(KEY, key)
                .query((row, index) -> new Result(row.getString("request_hash"), row.getLong("order_id")))
                .optional();
    }

    public void insert(long userId, UUID key, String requestHash, long orderId) {
        jdbc.sql("""
                INSERT INTO order_creation_requests (user_id, idempotency_key, request_hash, order_id)
                VALUES (:userId, :key, :requestHash, :orderId)
                """)
                .param(USER_ID, userId)
                .param(KEY, key)
                .param("requestHash", requestHash)
                .param("orderId", orderId)
                .update();
    }

    public record Result(String requestHash, long orderId) {}
}
