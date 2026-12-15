package bots.notifications;

import bots.channels.Channel;
import bots.notifications.persistence.DeliveryQueue;
import bots.notifications.persistence.OrderFeedRepository;
import bots.notifications.persistence.SubscriptionRepository;
import bots.platform.OrderUpdate;
import bots.web.Failure;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderSubscriptionService {
    private final SubscriptionRepository subscriptions;
    private final OrderFeedRepository feed;
    private final DeliveryQueue queue;

    public OrderSubscriptionService(
            SubscriptionRepository subscriptions, OrderFeedRepository feed, DeliveryQueue queue) {
        this.subscriptions = subscriptions;
        this.feed = feed;
        this.queue = queue;
    }

    record Subscription(Boolean enabled, Channel.Provider provider) {}

    Subscription get(long order, long user) {
        return subscriptions
                .findSubject(order, user)
                .map(subject -> new Subscription(true, Channel.Provider.fromSubject(subject)))
                .orElse(new Subscription(false, null));
    }

    @Transactional
    public Subscription change(long user, OrderUpdate card, String subject) {
        long order = card.id();
        if (subject == null) {
            subscriptions.delete(order, user);
        } else {
            if (!feed.lockForSubscription()) throw Failure.unavailable();
            feed.remember(card);
            if (!subscriptions.save(order, user, subject)) throw Failure.missing();
        }
        queue.rescheduleOrder(order);
        return get(order, user);
    }
}
