package bots;

import java.util.HashMap;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@Service
class Orders {
    private final JdbcClient db;

    Orders(JdbcClient db) {
        this.db = db;
    }

    record Subscription(Boolean enabled, Channel.Provider provider) {}

    Subscription get(long order, long user) {
        return db.sql("SELECT subject FROM subscriptions WHERE order_id=? AND user_id=?")
                .params(order, user)
                .query(String.class)
                .optional()
                .map(subject -> new Subscription(true, Channel.Provider.fromSubject(subject)))
                .orElse(new Subscription(false, null));
    }

    @Transactional
    public Subscription change(long user, OrderUpdate card, String subject) {
        long order = card.id();
        if (subject == null) {
            db.sql("DELETE FROM subscriptions WHERE order_id=? AND user_id=?")
                    .params(order, user)
                    .update();
        } else {
            boolean available = db.sql("SELECT NOT recovering FROM feed FOR SHARE")
                    .query(Boolean.class)
                    .optional()
                    .orElse(false);
            if (!available) throw Failure.unavailable();
            remember(card, false);
            int changed = db.sql("""
                    INSERT INTO subscriptions(order_id,user_id,subject) VALUES (?,?,?)
                    ON CONFLICT(order_id) DO UPDATE SET subject=excluded.subject
                    WHERE subscriptions.user_id=excluded.user_id
                    """).params(order, user, subject).update();
            if (changed == 0) throw Failure.missing();
        }
        schedule(order);
        return get(order, user);
    }

    String cursor() {
        return db.sql("SELECT position FROM feed")
                .query(String.class)
                .optional()
                .orElse(null);
    }

    @Transactional
    public boolean accept(String cursor, Platform.EventPage page) {
        if (cursor == null) {
            return db.sql("INSERT INTO feed(position,caught_up) VALUES (?,?) ON CONFLICT DO NOTHING")
                            .params(page.nextCursor(), !page.hasMore())
                            .update()
                    == 1;
        }
        if (db.sql("UPDATE feed SET position=?,checked_at=now(),caught_up=? WHERE position=? AND NOT recovering")
                        .params(page.nextCursor(), !page.hasMore(), cursor)
                        .update()
                == 0) return false;
        for (var event : page.events()) {
            if (db.sql("INSERT INTO inbox(event_key) VALUES (?) ON CONFLICT DO NOTHING")
                            .param("event:" + event.id())
                            .update()
                    == 0) continue;
            remember(event.order(), false);
            schedule(event.order().id());
        }
        return true;
    }

    private void remember(OrderUpdate order, boolean snapshotAfterRecovery) {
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

    private void schedule(long order) {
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

    record Subscriber(long orderId, long userId) {}

    List<Subscriber> subscriptions(long after) {
        return db.sql("SELECT order_id,user_id FROM subscriptions WHERE order_id>? ORDER BY order_id LIMIT 100")
                .param(after)
                .query((row, index) -> new Subscriber(row.getLong(1), row.getLong(2)))
                .list();
    }

    @Transactional
    public void reconcile(String expected, List<Subscriber> batch, List<OrderUpdate> statuses) {
        if (!db.sql("SELECT EXISTS (SELECT FROM feed WHERE position=? AND recovering FOR SHARE)")
                .param(expected)
                .query(Boolean.class)
                .single()) throw Failure.unavailable();
        var updates = new HashMap<Long, OrderUpdate>();
        for (var status : statuses) {
            if (updates.put(status.id(), status) != null) throw Failure.unavailable();
        }
        for (var item : batch) {
            long id = item.orderId();
            var match = updates.get(id);
            if (match == null) {
                db.sql("DELETE FROM subscriptions WHERE order_id=? AND user_id=?")
                        .params(id, item.userId())
                        .update();
            } else {
                remember(match, true);
            }
            schedule(id);
        }
    }

    boolean recovering() {
        return db.sql("SELECT recovering FROM feed")
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    boolean beginRecovery(String expected) {
        return db.sql("""
                UPDATE feed SET recovering=true,caught_up=false,generation=generation+1
                WHERE position=? AND NOT recovering
                """).param(expected).update() == 1;
    }

    void finishRecovery(String expected, String next) {
        if (db.sql("UPDATE feed SET position=?,recovering=false,caught_up=false WHERE position=? AND recovering")
                        .params(next, expected)
                        .update()
                != 1) throw Failure.unavailable();
    }

    void suspendFeed() {
        db.sql("UPDATE feed SET caught_up=false WHERE caught_up").update();
    }
}

@RestController
@RequestMapping("/integrations/v1/orders/{orderId}/subscription")
record SubscriptionController(Platform platform, Routes routes, Orders orders) {
    @GetMapping
    Orders.Subscription read(
            @PathVariable long orderId, @RequestHeader(value = "Authorization", required = false) String bearer) {
        platform.order(orderId, bearer);
        return orders.get(orderId, platform.me(bearer));
    }

    @PutMapping
    Orders.Subscription change(
            @PathVariable long orderId,
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @RequestBody Orders.Subscription input) {
        if (input.enabled() == null || input.enabled() != (input.provider() != null)) throw Failure.invalid();
        long user = platform.me(bearer);
        var card = platform.order(orderId, bearer);
        String subject = input.enabled() ? routes.recipient(user, input.provider()) : null;
        return orders.change(user, card, subject);
    }
}
