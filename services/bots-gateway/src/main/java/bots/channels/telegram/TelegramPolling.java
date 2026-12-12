package bots.channels.telegram;

import bots.notifications.BotUpdateService;
import bots.web.Failure;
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
public class TelegramPolling {
    private static final Logger LOG = LoggerFactory.getLogger(TelegramPolling.class);
    private final TelegramChannel telegram;
    private final BotUpdateService updates;
    private long offset;
    private boolean connected;

    public TelegramPolling(TelegramChannel telegram, BotUpdateService updates) {
        this.telegram = telegram;
        this.updates = updates;
    }

    @Scheduled(fixedDelay = 1000)
    public void poll() {
        try {
            var batch = telegram.updates(offset);
            if (!connected) LOG.info("Telegram polling connected");
            connected = true;
            for (var body : batch) {
                if (!body.path("update_id").isIntegralNumber()) throw Failure.invalid();
                updates.receive(telegram.parseUpdate(body));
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
