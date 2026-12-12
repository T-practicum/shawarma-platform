package bots.channels.max;

import bots.channels.Channel;
import bots.channels.LaunchData;
import bots.web.Failure;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "max.enabled", havingValue = "true")
class MaxChannel implements Channel {
    private final String token;
    private final String secret;
    private final String name;
    private final String support;
    private final ObjectMapper json;
    private final RestClient http;

    MaxChannel(
            @Value("${max.token}") String token,
            @Value("${max.secret}") String secret,
            @Value("${max.name}") String name,
            @Value("${max.url}") String url,
            @Value("${app.support}") String support,
            ObjectMapper json,
            RestClient.Builder builder) {
        if (token.isBlank()
                || !secret.matches("[A-Za-z0-9_-]{5,256}")
                || !name.matches("[A-Za-z0-9_]+")
                || !support.startsWith("https://"))
            throw new IllegalArgumentException("Проверьте настройки MAX и SUPPORT_URL");
        this.token = token;
        this.secret = secret;
        this.name = name;
        this.support = support;
        this.json = json;
        http = builder.clone()
                .baseUrl(url)
                .defaultHeader("Authorization", token)
                .build();
    }

    @Override
    public Provider provider() {
        return Provider.MAX;
    }

    @Override
    public String launchUrl(String payload) {
        return "https://max.ru/" + name + "?startapp=" + payload;
    }

    @Override
    public Identity verify(String raw) {
        var data = LaunchData.verify(raw, token, json);
        return new Identity(
                provider().prefix() + data.user().path("id").asString(), data.name(), null, data.timestamp());
    }

    @Override
    public Update parse(String header, JsonNode body) {
        Channel.checkSecret(header, secret);
        String type = body.path("update_type").asString("");
        long time = body.path("timestamp").asLong(0);
        String user;
        String key;
        boolean welcome;
        if (type.equals("message_created")) {
            var message = body.path("message");
            if (!"dialog".equals(message.path("recipient").path("chat_type").asString(""))
                    || message.path("sender").path("is_bot").asBoolean(false)) return null;
            user = message.path("sender").path("user_id").asString("");
            key = message.path("body").path("mid").asString("");
            welcome = message.path("body").path("text").asString("").matches("/start(?: .*)?");
        } else if (type.equals("bot_started") || type.equals("bot_stopped")) {
            user = body.path("user").path("user_id").asString("");
            key = type + ":" + time + ":" + user + ":" + body.path("chat_id").asString("");
            welcome = type.equals("bot_started");
        } else return null;
        if (time <= 0 || key.isBlank() || !user.matches("[1-9][0-9]{0,18}")) throw Failure.invalid();
        return new Update(
                "max:" + key,
                provider().prefix() + user,
                user,
                time,
                !type.equals("bot_stopped"),
                welcome ? Reply.START : null);
    }

    private Map<String, String> button(String text, String payload) {
        return Map.of("type", "open_app", "text", text, "web_app", name, "payload", payload);
    }

    @Override
    public Result send(String chat, Message message) {
        var buttons = message.orderId() == null
                ? List.of(
                        List.of(button("Заказать", "menu")),
                        List.of(
                                button("Мои заказы", "orders"),
                                Map.of("type", "link", "text", "Помощь", "url", support)))
                : List.of(List.of(button("Открыть заказ", "order_" + message.orderId())));
        try {
            var keyboard = Map.of("type", "inline_keyboard", "payload", Map.of("buttons", buttons));
            var result = http.post()
                    .uri("/messages?user_id={user}", chat)
                    .body(Map.of("text", message.text(), "attachments", List.of(keyboard)))
                    .retrieve()
                    .body(JsonNode.class);
            return result != null && result.hasNonNull("message") ? new Result(DeliveryState.SENT, 0) : Result.retry(0);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (status == 429) return Result.rateLimited(exception, 0);
            if (status == 403 && exception.getResponseBodyAsString().contains("chat.denied"))
                return new Result(DeliveryState.BLOCKED, 0);
            return status >= 500 ? Result.retry(0) : new Result(DeliveryState.FAILED, 0);
        }
    }
}
