package shawarma.customer.catalog.application;

import java.math.BigDecimal;
import java.util.List;

import shawarma.shared.menu.MenuCategory;
import shawarma.shared.media.PhotoView;

public record PublicMenuItemView(
        long id,
        String name,
        String description,
        BigDecimal basePrice,
        MenuCategory category,
        boolean available,
        List<PublicModifierView> modifiers,
        PhotoView photo) {
}
