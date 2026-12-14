package bots.channels.max;

import bots.channels.Channel.Message;
import java.util.List;
import java.util.Map;

record MaxMessages(String name, String support) {
    Map<String, Object> payload(Message message) {
        if (message.orderId() != null) {
            return keyboard(message.text(), List.of(List.of(openApp("Открыть заказ", "order_" + message.orderId()))));
        }
        var menu = openApp("Заказать", "menu");
        var orders = openApp("Мои заказы", "orders");
        var help = Map.of("type", "link", "text", "Помощь", "url", support);
        return switch (message.reply()) {
            case MENU -> keyboard("Выберите точку и блюдо в приложении.", List.of(List.of(menu)));
            case ORDERS -> keyboard("Посмотрите статус и историю заказов.", List.of(List.of(orders)));
            case HELP ->
                keyboard(
                        "Откройте меню через /menu. В корзине можно включить уведомления о готовности заказа. "
                                + "Проверить статус можно через /orders.",
                        List.of(List.of(menu), List.of(orders, help)));
            case START -> keyboard(message.text(), List.of(List.of(menu), List.of(orders, help)));
        };
    }

    private Map<String, String> openApp(String title, String payload) {
        return Map.of("type", "open_app", "text", title, "web_app", name, "payload", payload);
    }

    private static Map<String, Object> keyboard(String text, List<List<Map<String, String>>> buttons) {
        var keyboard = Map.of("type", "inline_keyboard", "payload", Map.of("buttons", buttons));
        return Map.of("text", text, "attachments", List.of(keyboard));
    }
}
