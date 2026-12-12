package bots;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class DeliveryQueue {
    record Job(String key, UUID lease, Long order, Channel.Reply reply, int attempt) {}

    record Target(String subject, String chat, long observedAt, OrderUpdate.Status status, String reason) {}

    private static final String FEED_READY =
            "EXISTS (SELECT FROM feed WHERE caught_up AND NOT recovering AND checked_at>now()-interval '30 seconds')";
    private final JdbcClient db;

    DeliveryQueue(JdbcClient db) {
        this.db = db;
    }

    boolean feedReady() {
        return db.sql("SELECT " + FEED_READY).query(Boolean.class).single();
    }

    boolean paused() {
        return db.sql("SELECT paused FROM delivery_control")
                .query(Boolean.class)
                .single();
    }

    Optional<Job> claim() {
        UUID lease = UUID.randomUUID();
        return db.sql("""
                UPDATE deliveries SET due_at=now()+interval '30 seconds',attempts=attempts+1,lease_id=?
                WHERE job_key=(SELECT job_key FROM deliveries WHERE state='PENDING' AND due_at<=now()
                    AND NOT (SELECT paused FROM delivery_control)
                    AND (welcome_subject IS NOT NULL OR %s)
                    ORDER BY due_at,job_key LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING job_key,order_id,reply_kind,attempts
                """.formatted(FEED_READY))
                .param(lease)
                .query((row, index) -> new Job(
                        row.getString(1),
                        lease,
                        row.getObject(2, Long.class),
                        Channel.Reply.valueOf(row.getString(3)),
                        row.getInt(4)))
                .optional();
    }

    Optional<Target> target(Job job) {
        return db.sql("""
                SELECT r.subject,r.chat_id,r.observed_at,o.status,o.reason FROM deliveries d
                LEFT JOIN subscriptions s ON s.order_id=d.order_id
                LEFT JOIN order_states o ON o.order_id=d.order_id
                JOIN routes r ON r.subject=coalesce(d.welcome_subject,s.subject)
                WHERE d.job_key=? AND d.lease_id=? AND d.state='PENDING'
                    AND d.due_at>now() AND r.available AND r.chat_id IS NOT NULL
                    AND (d.welcome_subject IS NOT NULL OR (s.user_id=r.user_id AND d.job_key=o.order_id || ':' || o.status))
                """)
                .params(job.key(), job.lease())
                .query((row, index) -> {
                    String status = row.getString(4);
                    return new Target(
                            row.getString(1),
                            row.getString(2),
                            row.getLong(3),
                            status == null ? null : OrderUpdate.Status.valueOf(status),
                            row.getString(5));
                })
                .optional();
    }

    boolean finish(Job job, Channel.DeliveryState state, long delay) {
        return db.sql("""
                UPDATE deliveries SET state=CASE WHEN state='PENDING' OR :result='SENT' THEN :result ELSE state END,
                    due_at=now() + :delay * interval '1 second',lease_id=NULL,
                    finished_at=CASE WHEN state='PENDING' AND :result='PENDING' THEN NULL ELSE now() END
                WHERE job_key=:key AND lease_id=:lease
                RETURNING state
                """)
                .param("result", state.name())
                .param("delay", delay)
                .param("key", job.key())
                .param("lease", job.lease())
                .query(String.class)
                .optional()
                .filter(state.name()::equals)
                .isPresent();
    }

    void defer(Job job) {
        db.sql("""
                UPDATE deliveries SET attempts=attempts-1,lease_id=NULL,due_at=now()+interval '1 second'
                WHERE job_key=? AND lease_id=?
                """).params(job.key(), job.lease()).update();
    }

    double feedAge() {
        return db.sql("SELECT extract(epoch from now()-checked_at) FROM feed")
                .query(Double.class)
                .optional()
                .orElse(Double.NaN);
    }

    double queueAge() {
        return db.sql(
                        "SELECT coalesce(extract(epoch from now()-min(created_at)),0) FROM deliveries WHERE state='PENDING'")
                .query(Double.class)
                .single();
    }

    long pending() {
        return db.sql("SELECT count(*) FROM deliveries WHERE state='PENDING'")
                .query(Long.class)
                .single();
    }
}
