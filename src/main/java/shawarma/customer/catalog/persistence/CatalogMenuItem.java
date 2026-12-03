package shawarma.customer.catalog.persistence;

import java.math.BigDecimal;

import shawarma.shared.menu.MenuCategory;
import shawarma.shared.media.PhotoView;

public record CatalogMenuItem(
        long id,
        String name,
        String description,
        BigDecimal basePrice,
        MenuCategory category,
        boolean available,
        PhotoView photo) {
}
