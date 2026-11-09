package shawarma.customer.catalog.persistence;

import java.math.BigDecimal;

import shawarma.shared.menu.ModifierType;

public record CatalogModifier(
        long id,
        long menuItemId,
        String name,
        BigDecimal price,
        ModifierType type,
        boolean available) {
}