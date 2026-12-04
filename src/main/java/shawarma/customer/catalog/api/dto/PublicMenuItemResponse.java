package shawarma.customer.catalog.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import shawarma.customer.catalog.application.PublicMenuItemView;
import shawarma.shared.media.PhotoView;
import shawarma.shared.menu.MenuCategory;

public record PublicMenuItemResponse(
        long id,
        String name,
        String description,
        @JsonProperty("base_price") BigDecimal basePrice,
        MenuCategory category,
        @JsonProperty("is_available") boolean available,
        List<PublicModifierResponse> modifiers,
        PhotoView photo) {

    public PublicMenuItemResponse {
        modifiers = List.copyOf(modifiers);
    }

    public static PublicMenuItemResponse from(PublicMenuItemView item) {
        List<PublicModifierResponse> modifiers = new ArrayList<>();

        for (var modifier : item.modifiers()) {
            modifiers.add(PublicModifierResponse.from(modifier));
        }

        return new PublicMenuItemResponse(
                item.id(),
                item.name(),
                item.description(),
                item.basePrice(),
                item.category(),
                item.available(),
                modifiers,
                item.photo());
    }
}
