package bots.notifications.persistence;

import bots.platform.OrderUpdate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OrderFeedRepository {
    private final JdbcClient db;

    public OrderFeedRepository(JdbcClient db) {
        this.db = db;
    }

    public boolean lockForSubscription() {
        return db.sql("SELECT NOT recovering FROM feed FOR SHARE")
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    public String cursor() {
        return db.sql("SELECT position FROM feed")
                .query(String.class)
                .optional()
                .orElse(null);
    }

    public boolean initialize(String position, boolean caughtUp) {
        return db.sql("INSERT INTO feed(position,caught_up) VALUES (?,?) ON CONFLICT DO NOTHING")
                        .params(position, caughtUp)
                        .update()
                == 1;
    }

    public boolean advance(String expected, String next, boolean caughtUp) {
        return db.sql("UPDATE feed SET position=?,checked_at=now(),caught_up=? WHERE position=? AND NOT recovering")
                        .params(next, caughtUp, expected)
                        .update()
                == 1;
    }

    public boolean lockForRecovery(String expected) {
        return db.sql("SELECT EXISTS (SELECT FROM feed WHERE position=? AND recovering FOR SHARE)")
                .param(expected)
                .query(Boolean.class)
                .single();
    }

    public boolean recovering() {
        return db.sql("SELECT recovering FROM feed")
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    public boolean beginRecovery(String expected) {
        return db.sql("""
                UPDATE feed SET recovering=true,caught_up=false,generation=generation+1
                WHERE position=? AND NOT recovering
                """).param(expected).update() == 1;
    }

    public boolean finishRecovery(String expected, String next) {
        return db.sql("UPDATE feed SET position=?,recovering=false,caught_up=false WHERE position=? AND recovering")
                        .params(next, expected)
                        .update()
                == 1;
    }

    public void suspendFeed() {
        db.sql("UPDATE feed SET caught_up=false WHERE caught_up").update();
    }

    public void remember(OrderUpdate order) {
        saveStatus(order, false);
    }

    public void restoreSnapshot(OrderUpdate order) {
        saveStatus(order, true);
    }

    private void saveStatus(OrderUpdate order, boolean snapshotAfterRecovery) {
        db.sql("""
                INSERT INTO order_states(order_id,status,reason,generation)
                SELECT ?,?,?,generation FROM feed WHERE singleton
                ON CONFLICT(order_id) DO UPDATE SET status=excluded.status,reason=excluded.reason,
                    generation=excluded.generation,updated_at=now()
                WHERE ? OR order_states.generation<>excluded.generation
                    OR (order_states.status NOT IN ('CANCELLED','COMPLETED')
                    AND array_position(ARRAY['CREATED','ACCEPTED','COOKING','READY','COMPLETED','CANCELLED'], order_states.status)
                      <= array_position(ARRAY['CREATED','ACCEPTED','COOKING','READY','COMPLETED','CANCELLED'], excluded.status))
                """)
                .param(order.id())
                .param(order.status().name())
                .param(order.reason())
                .param(snapshotAfterRecovery)
                .update();
    }
}
