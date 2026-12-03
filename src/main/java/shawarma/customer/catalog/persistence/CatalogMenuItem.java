package shawarma.customer.catalog.persistence;

import java.math.BigDecimal;
import shawarma.shared.media.PhotoView;
import shawarma.shared.menu.MenuCategory;

public record CatalogMenuItem(
        long id,
        String name,
        String description,
        BigDecimal basePrice,
        MenuCategory category,
        boolean available,
        PhotoView photo) {}
