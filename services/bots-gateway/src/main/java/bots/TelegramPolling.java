package bots;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

@Component
@ConditionalOnProperty(
        name = {"telegram.enabled", "telegram.polling"},
        havingValue = "true")
class TelegramPolling {
    private static final Logger LOG = LoggerFactory.getLogger(TelegramPolling.class);
    private final Telegram telegram;
    private final Routes routes;
    private long offset;
    private boolean connected;

    TelegramPolling(Telegram telegram, Routes routes) {
        this.telegram = telegram;
        this.routes = routes;
    }

    @Scheduled(fixedDelay = 1000)
    void poll() {
        try {
            var updates = telegram.updates(offset);
            if (!connected) LOG.info("Telegram polling connected");
            connected = true;
            for (var body : updates) {
                if (!body.path("update_id").isIntegralNumber()) throw Failure.invalid();
                routes.receive(telegram.parseUpdate(body));
                offset = body.path("update_id").asLong() + 1;
            }
        } catch (RuntimeException error) {
            connected = false;
            String reason = error instanceof RestClientResponseException response
                    ? response.getStatusCode().toString()
                    : error.getClass().getSimpleName();
            LOG.warn("Telegram polling unavailable: {}", reason);
        }
    }
}
