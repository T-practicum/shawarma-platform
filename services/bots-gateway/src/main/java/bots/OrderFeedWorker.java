package bots;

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
record OrderFeedWorker(Orders orders, Platform platform) {
    private static final Logger LOG = LoggerFactory.getLogger(OrderFeedWorker.class);

    @PostConstruct
    void start() {
        orders.suspendFeed();
    }

    @Scheduled(fixedDelayString = "${bots.poll-ms:1500}", initialDelayString = "${bots.initial-ms:0}")
    void poll() {
        String position = orders.cursor();
        try {
            if (orders.recovering()) {
                recover(position);
                return;
            }
            for (int pageNumber = 0; pageNumber < 20; pageNumber++) {
                Platform.EventPage page;
                try {
                    page = platform.events(position);
                } catch (Failure failure) {
                    if (!"ORDER_EVENT_CURSOR_STALE".equals(failure.code)
                            && !"ORDER_EVENT_CURSOR_AHEAD".equals(failure.code)) throw failure;
                    if (orders.beginRecovery(position)) recover(position);
                    return;
                }
                if (!orders.accept(position, page) || !page.hasMore()) return;
                position = page.nextCursor();
            }
        } catch (Failure error) {
            orders.suspendFeed();
            LOG.warn("Order feed unavailable: {}", error.code);
        } catch (RestClientException | JacksonException error) {
            orders.suspendFeed();
            LOG.warn("Order feed unavailable: {}", error.getClass().getSimpleName());
        }
    }

    private void recover(String expected) {
        var start = platform.events(null);
        long after = 0;
        while (true) {
            var batch = orders.subscriptions(after);
            if (batch.isEmpty()) break;
            orders.reconcile(expected, batch, platform.statuses(batch));
            after = batch.getLast().orderId();
        }
        orders.finishRecovery(expected, start.nextCursor());
    }
}
