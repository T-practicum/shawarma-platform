package bots.maintenance;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class CleanupRepository {
    private final JdbcClient db;

    CleanupRepository(JdbcClient db) {
        this.db = db;
    }

    void deleteExpiredRecords() {
        db.sql("DELETE FROM pairings WHERE expires_at<now()-interval '1 day'").update();
        db.sql("DELETE FROM tickets WHERE expires_at<now()-interval '1 hour'").update();
        db.sql("DELETE FROM inbox WHERE received_at<now()-interval '7 days'").update();
        db.sql("""
                DELETE FROM deliveries d WHERE d.state<>'PENDING' AND (d.lease_id IS NULL OR d.due_at<=now())
                    AND ((d.welcome_subject IS NOT NULL
                            AND coalesce(d.finished_at,d.created_at)<now()-interval '7 days')
                        OR (coalesce(d.finished_at,d.created_at)<now()-interval '30 days'
                            AND EXISTS (SELECT FROM order_states o WHERE o.order_id=d.order_id AND o.status='COMPLETED')))
                """).update();
        // Подписки участвуют в сверке после восстановления. Историю отправки отмены
        // оставляем отдельно, чтобы повторная подписка не дублировала уведомление.
        db.sql("""
                DELETE FROM subscriptions s USING order_states o
                WHERE s.order_id=o.order_id AND o.status IN ('COMPLETED','CANCELLED')
                  AND o.updated_at<now()-interval '30 days'
                  AND NOT EXISTS (
                      SELECT FROM deliveries d WHERE d.order_id=o.order_id
                        AND (d.state='PENDING' OR (d.lease_id IS NOT NULL AND d.due_at>now())))
                """).update();
        db.sql("""
                DELETE FROM order_states o WHERE updated_at<now()-interval '1 day'
                AND NOT EXISTS (SELECT FROM subscriptions WHERE order_id=o.order_id)
                AND NOT EXISTS (SELECT FROM deliveries WHERE order_id=o.order_id)
                """).update();
    }
}
