package shawarma.customer.cart.api;

import java.util.ArrayList;
import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shawarma.customer.auth.security.CustomerPrincipal;
import shawarma.customer.cart.api.dto.CartRequests;
import shawarma.customer.cart.api.dto.CartResponse;
import shawarma.customer.cart.application.CartService;

@RestController
@RequestMapping("/api/v1/cart")
@RequiredArgsConstructor
public class CartController {

    private final CartService carts;

    @GetMapping
    public CartResponse get(
            @AuthenticationPrincipal CustomerPrincipal customer) {

        return CartResponse.from(carts.get(customer.userId()));
    }

    @PostMapping("/items")
    public ResponseEntity<CartResponse> add(
            @AuthenticationPrincipal CustomerPrincipal customer,
            @Valid @RequestBody CartRequests.Add request) {

        List<Long> modifierIds = new ArrayList<>();

        for (var modifier : request.selectedModifiers()) {
            modifierIds.add(modifier.modifierId());
        }

        var result = carts.add(
                customer.userId(),
                request.menuItemId(),
                request.quantity(),
                modifierIds);

        HttpStatus status = result.created()
                ? HttpStatus.CREATED
                : HttpStatus.OK;

        return ResponseEntity.status(status)
                .body(CartResponse.from(result.cart()));
    }

    @PatchMapping("/items/{itemId}")
    public CartResponse update(
            @AuthenticationPrincipal CustomerPrincipal customer,
            @PathVariable long itemId,
            @Valid @RequestBody CartRequests.Update request) {

        return CartResponse.from(carts.update(
                customer.userId(),
                itemId,
                request.quantity()));
    }

    @DeleteMapping("/items/{itemId}")
    public CartResponse delete(
            @AuthenticationPrincipal CustomerPrincipal customer,
            @PathVariable long itemId) {

        return CartResponse.from(carts.delete(
                customer.userId(),
                itemId));
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clear(
            @AuthenticationPrincipal CustomerPrincipal customer) {

        carts.clear(customer.userId());
    }
}