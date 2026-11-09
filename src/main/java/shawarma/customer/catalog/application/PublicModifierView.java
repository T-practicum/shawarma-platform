package shawarma.customer.catalog.application;

import java.math.BigDecimal;

import shawarma.shared.menu.ModifierType;

public record PublicModifierView(
        long id,
        String name,
        BigDecimal price,
        ModifierType type,
        boolean available) {
}