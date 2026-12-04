package shawarma.customer.cart.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public record AddCartItemRequest(
        @NotNull @Positive @JsonProperty("menu_item_id") Long menuItemId,
        @NotNull @Min(1) Integer quantity,
        @Valid @JsonProperty("selected_modifiers") List<@NotNull ModifierRef> selectedModifiers) {

    public AddCartItemRequest {
        selectedModifiers = selectedModifiers == null
                ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(selectedModifiers));
    }

    public record ModifierRef(
            @NotNull @Positive @JsonProperty("modifier_id") Long modifierId) {}
}
