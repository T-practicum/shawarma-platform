package shawarma.shared.order;

import java.math.BigDecimal;

import shawarma.shared.menu.ModifierType;

/** Снимок модификатора в order_items.modifiers_snapshot. */
public record ModifierSnapshot(ModifierType type, String name, BigDecimal price) {
}
