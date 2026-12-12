package bots.notifications;

import bots.notifications.persistence.DeliveryQueue;
import bots.notifications.persistence.InboxRepository;
import bots.notifications.persistence.OrderFeedRepository;
import bots.notifications.persistence.SubscriptionRepository;
import bots.platform.OrderUpdate;
import bots.platform.PlatformOrdersClient.EventPage;
import bots.platform.PlatformOrdersClient.OrderKey;
import bots.web.Failure;
import java.util.HashMap;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderFeedService {
    private final OrderFeedRepository feed;
    private final SubscriptionRepository subscriptions;
    private final InboxRepository inbox;
    private final DeliveryQueue queue;

    public OrderFeedService(
            OrderFeedRepository feed,
            SubscriptionRepository subscriptions,
            InboxRepository inbox,
            DeliveryQueue queue) {
        this.feed = feed;
        this.subscriptions = subscriptions;
        this.inbox = inbox;
        this.queue = queue;
    }

    @Transactional
    public boolean accept(String cursor, EventPage page) {
        if (cursor == null) {
            return feed.initialize(page.nextCursor(), !page.hasMore());
        }
        if (!feed.advance(cursor, page.nextCursor(), !page.hasMore())) return false;
        for (var event : page.events()) {
            if (!inbox.recordIfNew("event:" + event.id())) continue;
            feed.remember(event.order());
            queue.rescheduleOrder(event.order().id());
        }
        return true;
    }

    @Transactional
    public void reconcile(String expected, List<OrderKey> batch, List<OrderUpdate> statuses) {
        if (!feed.lockForRecovery(expected)) throw Failure.unavailable();
        var updates = new HashMap<Long, OrderUpdate>();
        for (var status : statuses) {
            if (updates.put(status.id(), status) != null) throw Failure.unavailable();
        }
        for (var item : batch) {
            var match = updates.get(item.orderId());
            if (match == null) {
                subscriptions.delete(item.orderId(), item.userId());
            } else {
                feed.restoreSnapshot(match);
            }
            queue.rescheduleOrder(item.orderId());
        }
    }
}
