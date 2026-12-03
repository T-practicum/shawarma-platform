package shawarma.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.validation.Validation;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import shawarma.business.menu.api.dto.StopListItem;
import shawarma.business.menu.api.dto.StopListRequest;
import shawarma.customer.cart.api.dto.AddCartItemRequest;
import shawarma.customer.cart.api.dto.AddCartItemRequest.ModifierRef;

class RequestCollectionContractTest {

    @Test
    void cartRequestCopiesTheListAndLetsBeanValidationRejectNullItems() {
        var modifiers = new ArrayList<ModifierRef>();
        modifiers.add(null);
        var request = new AddCartItemRequest(1L, 1, modifiers);

        modifiers.clear();

        assertThat(request.selectedModifiers()).hasSize(1).containsNull();
        assertThatThrownBy(() -> request.selectedModifiers().clear()).isInstanceOf(UnsupportedOperationException.class);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(request)).hasSize(1);
        }
    }

    @Test
    void stopListRequestCopiesTheListAndLetsBeanValidationRejectNullItems() {
        var items = new ArrayList<StopListItem>();
        items.add(null);
        var request = new StopListRequest(items);

        items.clear();

        assertThat(request.items()).hasSize(1).containsNull();
        assertThatThrownBy(() -> request.items().clear()).isInstanceOf(UnsupportedOperationException.class);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(request)).hasSize(1);
        }
    }
}
