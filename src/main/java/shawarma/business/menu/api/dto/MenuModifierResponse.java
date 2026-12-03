package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import shawarma.business.menu.application.MenuItemView.ModifierView;
import shawarma.shared.menu.ModifierType;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record MenuModifierResponse(
        long id,
        String name,
        BigDecimal price,
        ModifierType type,
        @JsonProperty("is_available") boolean available) {

    public static MenuModifierResponse from(ModifierView modifier) {
        return new MenuModifierResponse(
                modifier.id(), modifier.name(), modifier.price(), modifier.type(), modifier.available());
    }
}
