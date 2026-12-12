package bots;

import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "telegram.enabled", havingValue = "true")
class Telegram implements Channel {
    private static final Logger LOG = LoggerFactory.getLogger(Telegram.class);
    private static final String MENU_TITLE = "Открыть приложение";
    private volatile boolean menuReady;
    private final String token;
    private final String secret;
    private final String launch;
    private final String app;
    private final String support;
    private final ObjectMapper json;
    private final RestClient http;

    Telegram(
            @Value("${telegram.token}") String token,
            @Value("${telegram.secret}") String secret,
            @Value("${telegram.name}") String name,
            @Value("${telegram.url}") String url,
            @Value("${app.url}") String app,
            @Value("${app.support}") String support,
            ObjectMapper json,
            RestClient.Builder builder) {
        if (token.isBlank()
                || !secret.matches("[A-Za-z0-9_-]{1,256}")
                || !name.matches("[A-Za-z0-9_]+")
                || !app.startsWith("https://")
                || !support.startsWith("https://"))
            throw new IllegalArgumentException("Проверьте настройки Telegram, PUBLIC_APP_URL и SUPPORT_URL");
        this.token = token;
        this.secret = secret;
        this.launch = "https://t.me/" + name + "?startapp=";
        this.app = app;
        this.support = support;
        this.json = json;
        this.http = builder.clone().baseUrl(url + "/bot" + token).build();
    }

    @Scheduled(fixedDelay = 30000, initialDelayString = "${bots.initial-ms:0}")
    void configureMenu() {
        if (menuReady) return;
        try {
            menuReady = menuMatches();
            if (!menuReady) {
                var button = Map.of("type", "web_app", "text", MENU_TITLE, "web_app", Map.of("url", app));
                http.post()
                        .uri("/setChatMenuButton")
                        .body(Map.of("menu_button", button))
                        .retrieve()
                        .toBodilessEntity();
                menuReady = menuMatches();
            }
            if (menuReady) LOG.info("Telegram menu configured");
            else LOG.warn("Telegram menu update pending");
        } catch (org.springframework.web.client.RestClientException error) {
            // В тексте исключения может оказаться токен бота из URL, поэтому логируем только тип ошибки.
            LOG.warn("Telegram menu unavailable: {}", error.getClass().getSimpleName());
        }
    }

    private boolean menuMatches() {
        var response =
                http.post().uri("/getChatMenuButton").body(Map.of()).retrieve().body(JsonNode.class);
        if (response == null || !response.path("ok").asBoolean(false)) return false;
        var button = response.path("result");
        String url = button.at("/web_app/url").asString("");
        return "web_app".equals(button.path("type").asString(""))
                && MENU_TITLE.equals(button.path("text").asString(""))
                && (url.equals(app) || url.equals(app + "/"));
    }

    public Provider provider() {
        return Provider.TELEGRAM;
    }

    public String launchUrl(String payload) {
        return launch + payload;
    }

    public Identity verify(String raw) {
        LaunchData data = LaunchData.verify(raw, token, json);
        String id = data.user().path("id").asString();
        return new Identity(
                provider().prefix() + id,
                data.name(),
                data.user().path("allows_write_to_pm").asBoolean(false) ? id : null,
                data.timestamp());
    }

    public Update parse(String header, JsonNode body) {
        Channel.checkSecret(header, secret);
        return parseUpdate(body);
    }

    JsonNode updates(long offset) {
        var response = http.post()
                .uri("/getUpdates")
                .body(Map.of("offset", offset, "timeout", 3, "allowed_updates", List.of("message", "my_chat_member")))
                .retrieve()
                .body(JsonNode.class);
        if (response == null
                || !response.path("ok").asBoolean(false)
                || !response.path("result").isArray()) throw Failure.unavailable();
        return response.path("result");
    }

    Update parseUpdate(JsonNode body) {
        boolean membership = body.has("my_chat_member");
        JsonNode event = body.path(membership ? "my_chat_member" : "message");
        JsonNode chat = event.path("chat");
        if (!"private".equals(chat.path("type").asString(""))) return null;
        String id = chat.path("id").asString("");
        if (!id.matches("[1-9][0-9]*")
                || !body.path("update_id").isIntegralNumber()
                || !event.path("date").isIntegralNumber()) throw Failure.invalid();
        String text = event.path("text").asString("").strip();
        Reply reply = text.matches("/start(?:@[a-zA-Z0-9_]+)?(?: .*)?") ? Reply.START : null;
        if (reply == null) {
            reply = switch (text) {
                case "Заказать", "/menu" -> Reply.MENU;
                case "Мои заказы", "/orders" -> Reply.ORDERS;
                case "Помощь", "/help" -> Reply.HELP;
                default -> null;
            };
        }
        if (!membership
                && (!id.equals(event.path("from").path("id").asString(""))
                        || (reply == null && !event.has("write_access_allowed")))) return null;
        String status = event.path("new_chat_member").path("status").asString("");
        return new Update(
                "telegram:" + body.path("update_id").asString(),
                provider().prefix() + id,
                id,
                event.path("date").asLong() * 1000,
                !membership || status.equals("member"),
                membership ? null : reply);
    }

    private Map<String, Object> webApp(String title, String startParam) {
        String url = startParam.isEmpty()
                ? app
                : org.springframework.web.util.UriComponentsBuilder.fromUriString(app)
                        .replaceQueryParam("tgWebAppStartParam", startParam)
                        .build()
                        .toUriString();
        return Map.of("text", title, "web_app", Map.of("url", url));
    }

    private Map<String, Object> payload(String chat, Message message) {
        if (message.orderId() == null && message.reply() == Reply.START) {
            return Map.of(
                    "chat_id",
                    chat,
                    "text",
                    "Нажмите «" + MENU_TITLE + "» рядом с полем ввода, чтобы выбрать блюдо.\n\n"
                            + "/menu — заказать\n/orders — мои заказы\n/help — помощь",
                    "reply_markup",
                    Map.of("remove_keyboard", true));
        }
        var buttons = message.orderId() != null
                ? List.of(List.of(webApp("Открыть заказ", "order_" + message.orderId())))
                : message.reply() == Reply.ORDERS
                        ? List.of(List.of(webApp("Мои заказы", "orders")))
                        : List.of(
                                List.of(webApp("Заказать", "")),
                                List.of(webApp("Мои заказы", "orders"), Map.of("text", "Помощь", "url", support)));
        String text = message.orderId() == null && message.reply() == Reply.HELP
                ? "Выберите точку и блюдо в приложении. В корзине можно включить уведомления о готовности заказа."
                : message.text();
        return Map.of("chat_id", chat, "text", text, "reply_markup", Map.of("inline_keyboard", buttons));
    }

    public Result send(String chat, Message message) {
        try {
            JsonNode response = http.post()
                    .uri("/sendMessage")
                    .body(payload(chat, message))
                    .retrieve()
                    .body(JsonNode.class);
            return response != null && response.path("ok").asBoolean(false)
                    ? new Result(DeliveryState.SENT, 0)
                    : Result.retry(0);
        } catch (RestClientResponseException error) {
            int status = error.getStatusCode().value();
            if (status == 403) return new Result(DeliveryState.BLOCKED, 0);
            if (status == 429) {
                try {
                    JsonNode body = json.readTree(error.getResponseBodyAsByteArray());
                    return Result.rateLimited(
                            error, body.path("parameters").path("retry_after").asLong(0));
                } catch (tools.jackson.core.JacksonException invalidBody) {
                    return Result.rateLimited(error, 0);
                }
            }
            return status >= 500 ? Result.retry(0) : new Result(DeliveryState.FAILED, 0);
        }
    }
}
