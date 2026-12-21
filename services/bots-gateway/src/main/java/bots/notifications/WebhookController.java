package bots.notifications;

import bots.channels.Channel;
import bots.channels.ChannelRegistry;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
record WebhookController(ChannelRegistry channels, BotUpdateService updates) {
    @PostMapping("/integrations/v1/webhooks/telegram")
    void telegram(
            @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secret,
            @RequestBody JsonNode body) {
        updates.receive(channels.require(Channel.Provider.TELEGRAM).parse(secret, body));
    }

    @PostMapping("/integrations/v1/webhooks/max")
    void max(
            @RequestHeader(value = "X-Max-Bot-Api-Secret", required = false) String secret,
            @RequestBody JsonNode body) {
        updates.receive(channels.require(Channel.Provider.MAX).parse(secret, body));
    }
}
