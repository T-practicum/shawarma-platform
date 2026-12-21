package bots.notifications.persistence;

import bots.platform.PlatformOrdersClient.OrderKey;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SubscriptionRepository {
    private final JdbcClient db;

    public SubscriptionRepository(JdbcClient db) {
        this.db = db;
    }

    public Optional<String> findSubject(long order, long user) {
        return db.sql("SELECT subject FROM subscriptions WHERE order_id=? AND user_id=?")
                .params(order, user)
                .query(String.class)
                .optional();
    }

    public void delete(long order, long user) {
        db.sql("DELETE FROM subscriptions WHERE order_id=? AND user_id=?")
                .params(order, user)
                .update();
    }

    public boolean save(long order, long user, String subject) {
        return db.sql("""
                    INSERT INTO subscriptions(order_id,user_id,subject) VALUES (?,?,?)
                    ON CONFLICT(order_id) DO UPDATE SET subject=excluded.subject
                    WHERE subscriptions.user_id=excluded.user_id
                    """).params(order, user, subject).update() == 1;
    }

    public List<OrderKey> findBatchAfter(long after) {
        return db.sql("SELECT order_id,user_id FROM subscriptions WHERE order_id>? ORDER BY order_id LIMIT 100")
                .param(after)
                .query((row, index) -> new OrderKey(row.getLong(1), row.getLong(2)))
                .list();
    }
}
