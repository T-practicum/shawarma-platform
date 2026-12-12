package bots.notifications;

import bots.notifications.persistence.OrderFeedRepository;
import bots.notifications.persistence.SubscriptionRepository;
import bots.platform.PlatformOrdersClient;
import bots.platform.PlatformOrdersClient.EventPage;
import bots.web.Failure;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;

@Component
@DependsOnDatabaseInitialization
public record OrderFeedWorker(
        OrderFeedService orders,
        OrderFeedRepository feed,
        SubscriptionRepository subscriptions,
        PlatformOrdersClient platform) {
    private static final Logger LOG = LoggerFactory.getLogger(OrderFeedWorker.class);

    @PostConstruct
    void start() {
        feed.suspendFeed();
    }

    @Scheduled(fixedDelayString = "${bots.poll-ms:1500}", initialDelayString = "${bots.initial-ms:0}")
    public void poll() {
        String position = feed.cursor();
        try {
            if (feed.recovering()) {
                recover(position);
                return;
            }
            readPages(position);
        } catch (Failure error) {
            feed.suspendFeed();
            LOG.warn("Order feed unavailable: {}", error.code);
        } catch (RestClientException | JacksonException error) {
            feed.suspendFeed();
            LOG.warn("Order feed unavailable: {}", error.getClass().getSimpleName());
        }
    }

    private void readPages(String position) {
        for (int pageNumber = 0; pageNumber < 20; pageNumber++) {
            EventPage page;
            try {
                page = platform.events(position);
            } catch (Failure failure) {
                if (!"ORDER_EVENT_CURSOR_STALE".equals(failure.code)
                        && !"ORDER_EVENT_CURSOR_AHEAD".equals(failure.code)) throw failure;
                if (feed.beginRecovery(position)) recover(position);
                return;
            }
            if (!orders.accept(position, page) || !page.hasMore()) return;
            position = page.nextCursor();
        }
    }

    private void recover(String expected) {
        // Берём курсор до сверки, чтобы затем прочитать события, пришедшие во время неё.
        var start = platform.events(null);
        long after = 0;
        while (true) {
            var batch = subscriptions.findBatchAfter(after);
            if (batch.isEmpty()) break;
            orders.reconcile(expected, batch, platform.statuses(batch));
            after = batch.getLast().orderId();
        }
        if (!feed.finishRecovery(expected, start.nextCursor())) throw Failure.unavailable();
    }
}
