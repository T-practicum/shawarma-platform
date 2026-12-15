package bots.channels.telegram;

import bots.channels.Channel.Message;
import bots.channels.Channel.Reply;
import java.util.List;
import java.util.Map;
import org.springframework.web.util.UriComponentsBuilder;

record TelegramMessages(String app, String support) {
    static final String MENU_TITLE = "Открыть приложение";

    Map<String, Object> payload(String chat, Message message) {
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
        String text = message.orderId() == null && message.reply() == Reply.HELP
                ? "Выберите точку и блюдо в приложении. В корзине можно включить уведомления о готовности заказа."
                : message.text();
        return Map.of("chat_id", chat, "text", text, "reply_markup", Map.of("inline_keyboard", buttons(message)));
    }

    private List<List<Map<String, Object>>> buttons(Message message) {
        if (message.orderId() != null) {
            return List.of(List.of(webApp("Открыть заказ", "order_" + message.orderId())));
        }
        var orders = webApp("Мои заказы", "orders");
        if (message.reply() == Reply.ORDERS) return List.of(List.of(orders));
        return List.of(List.of(webApp("Заказать", "")), List.of(orders, Map.of("text", "Помощь", "url", support)));
    }

    private Map<String, Object> webApp(String title, String startParam) {
        String url = startParam.isEmpty()
                ? app
                : UriComponentsBuilder.fromUriString(app)
                        .replaceQueryParam("tgWebAppStartParam", startParam)
                        .build()
                        .toUriString();
        return Map.of("text", title, "web_app", Map.of("url", url));
    }
}
