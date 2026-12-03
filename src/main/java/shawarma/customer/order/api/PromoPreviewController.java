package shawarma.customer.order.api;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import shawarma.customer.auth.security.CustomerPrincipal;
import shawarma.customer.order.api.dto.PromoPreviewRequest;
import shawarma.customer.order.api.dto.PromoPreviewResponse;
import shawarma.customer.order.application.OrderCreationService;

@RestController
@RequiredArgsConstructor
public class PromoPreviewController {

    private final OrderCreationService checkout;

    @PostMapping("/api/v1/cart/promo-code/preview")
    public PromoPreviewResponse previewPromo(@AuthenticationPrincipal CustomerPrincipal customer,
                                            @Valid @RequestBody PromoPreviewRequest request) {
        var price = checkout.previewPromo(customer.userId(), request.promoCode());
        return new PromoPreviewResponse(price.subtotalAmount(), price.discountAmount(), price.totalAmount());
    }
}
