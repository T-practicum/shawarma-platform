package bots.notifications.persistence;

import bots.channels.Channel;
import bots.platform.OrderUpdate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DeliveryQueue {
    public record Job(String key, UUID lease, Long order, Channel.Reply reply, int attempt) {}

    public record Target(String subject, String chat, long observedAt, OrderUpdate.Status status, String reason) {}

    private static final String FEED_READY =
            "EXISTS (SELECT FROM feed WHERE caught_up AND NOT recovering AND checked_at>now()-interval '30 seconds')";
    private final JdbcClient db;

    public DeliveryQueue(JdbcClient db) {
        this.db = db;
    }

    public void enqueueReply(Channel.Update update) {
        String job = "welcome:" + update.key();
        db.sql("INSERT INTO deliveries(job_key,welcome_subject,reply_kind) VALUES (?,?,?) ON CONFLICT DO NOTHING")
                .params(job, update.subject(), update.reply().name())
                .update();
    }

    public void rescheduleOrder(long order) {
        db.sql("""
                UPDATE deliveries SET state='CANCELLED',finished_at=now()
                WHERE order_id=? AND state='PENDING'
                AND NOT EXISTS (SELECT 1 FROM subscriptions s JOIN order_states o USING(order_id)
                    WHERE s.order_id=deliveries.order_id AND deliveries.job_key=o.order_id || ':' || o.status)
                """).param(order).update();
        db.sql("""
                INSERT INTO deliveries(job_key,order_id)
                SELECT o.order_id || ':' || o.status,o.order_id FROM order_states o JOIN subscriptions USING(order_id)
                WHERE o.order_id=? AND o.status IN ('READY','CANCELLED')
                ON CONFLICT(job_key) DO UPDATE SET state='PENDING',
                    due_at=CASE WHEN deliveries.lease_id IS NULL THEN now() ELSE deliveries.due_at END,
                    attempts=CASE WHEN deliveries.lease_id IS NULL THEN 0 ELSE deliveries.attempts END,
                    finished_at=NULL
                WHERE deliveries.state='CANCELLED'
                """).param(order).update();
    }

    public boolean feedReady() {
        return db.sql("SELECT " + FEED_READY).query(Boolean.class).single();
    }

    public boolean paused() {
        return db.sql("SELECT paused FROM delivery_control")
                .query(Boolean.class)
                .single();
    }

    public Optional<Job> claim(Channel.Provider provider) {
        UUID lease = UUID.randomUUID();
        return db.sql("""
                UPDATE deliveries SET due_at=now()+interval '30 seconds',attempts=attempts+1,lease_id=?
                WHERE job_key=(SELECT d.job_key FROM deliveries d
                    LEFT JOIN subscriptions s ON s.order_id=d.order_id
                    WHERE d.state='PENDING' AND d.due_at<=now()
                    AND starts_with(coalesce(d.welcome_subject,s.subject),?)
                    AND NOT (SELECT paused FROM delivery_control)
                    AND (d.welcome_subject IS NOT NULL OR %s)
                    ORDER BY d.due_at,d.job_key LIMIT 1 FOR UPDATE OF d SKIP LOCKED)
                RETURNING job_key,order_id,reply_kind,attempts
                """.formatted(FEED_READY))
                .params(lease, provider.prefix())
                .query((row, index) -> new Job(
                        row.getString(1),
                        lease,
                        row.getObject(2, Long.class),
                        Channel.Reply.valueOf(row.getString(3)),
                        row.getInt(4)))
                .optional();
    }

    public Optional<Target> target(Job job) {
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

    public boolean finish(Job job, Channel.DeliveryState state, long delay) {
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

    public void defer(Job job) {
        db.sql("""
                UPDATE deliveries SET attempts=attempts-1,lease_id=NULL,due_at=now()+interval '1 second'
                WHERE job_key=? AND lease_id=?
                """).params(job.key(), job.lease()).update();
    }

    public double feedAge() {
        return db.sql("SELECT extract(epoch from now()-checked_at) FROM feed")
                .query(Double.class)
                .optional()
                .orElse(Double.NaN);
    }

    public double queueAge() {
        return db.sql(
                        "SELECT coalesce(extract(epoch from now()-min(created_at)),0) FROM deliveries WHERE state='PENDING'")
                .query(Double.class)
                .single();
    }

    public double queueAge(Channel.Provider provider) {
        return db.sql("""
                SELECT coalesce(extract(epoch from now()-min(d.created_at)),0)
                FROM deliveries d LEFT JOIN subscriptions s ON s.order_id=d.order_id
                WHERE d.state='PENDING' AND starts_with(coalesce(d.welcome_subject,s.subject),?)
                """).param(provider.prefix()).query(Double.class).single();
    }

    public long pending() {
        return db.sql("SELECT count(*) FROM deliveries WHERE state='PENDING'")
                .query(Long.class)
                .single();
    }
}
