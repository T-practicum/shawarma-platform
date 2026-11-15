package shawarma.customer.catalog.api.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonProperty;
import shawarma.customer.catalog.application.PublicModifierView;
import shawarma.shared.menu.ModifierType;

public record PublicModifierResponse(
        long id,
        String name,
        BigDecimal price,
        ModifierType type,
        @JsonProperty("is_available") boolean available) {

    public static PublicModifierResponse from(PublicModifierView modifier) {
        return new PublicModifierResponse(
                modifier.id(),
                modifier.name(),
                modifier.price(),
                modifier.type(),
                modifier.available());
    }
}