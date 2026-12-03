package shawarma.shared.order;

import java.math.BigDecimal;
import java.util.List;

/**
 * Состав и цены позиции на момент оформления заказа. После не меняются.
 *
 * @param menuItemId ссылка на блюдо, может быть null
 * @param modifiersSnapshot снимки модификаторов; null, если их нет
 */
public record OrderItemSnapshot(
        Long menuItemId,
        String dishName,
        BigDecimal basePrice,
        int quantity,
        BigDecimal subtotal,
        List<ModifierSnapshot> modifiersSnapshot) {

    public OrderItemSnapshot {
        if (modifiersSnapshot != null) {
            modifiersSnapshot = List.copyOf(modifiersSnapshot);
        }
    }
}
