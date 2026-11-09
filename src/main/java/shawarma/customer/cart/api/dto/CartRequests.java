package shawarma.customer.cart.api.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public final class CartRequests {

    private CartRequests() {
    }

    public record Add(
            @NotNull
            @Positive
            @JsonProperty("menu_item_id")
            Long menuItemId,

            @NotNull
            @Min(1)
            Integer quantity,

            @Valid
            @JsonProperty("selected_modifiers")
            List<@NotNull ModifierRef> selectedModifiers) {

        public Add {
            if (selectedModifiers == null) {
                selectedModifiers = List.of();
            }
        }
    }

    public record Update(
            @NotNull
            @Min(1)
            Integer quantity) {
    }

    public record ModifierRef(
            @NotNull
            @Positive
            @JsonProperty("modifier_id")
            Long modifierId) {
    }
}