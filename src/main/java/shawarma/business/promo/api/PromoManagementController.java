package shawarma.business.promo.api;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.promo.api.dto.PromoCodeCreateRequest;
import shawarma.business.promo.api.dto.PromoCodeCreatedResponse;
import shawarma.business.promo.api.dto.PromoCodesResponse;
import shawarma.business.promo.application.PromoManagementService;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/business/places/{placeId}/promo-codes")
public class PromoManagementController {

    private final PromoManagementService promos;

    @GetMapping
    public PromoCodesResponse listPlacePromoCodes(
            @PathVariable long placeId,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String cursor) {
        return PromoCodesResponse.from(promos.list(placeId, limit, cursor));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PromoCodeCreatedResponse create(
            @PathVariable long placeId, @Valid @RequestBody PromoCodeCreateRequest request) {
        return PromoCodeCreatedResponse.from(promos.create(placeId, request.toCommand()));
    }

    @DeleteMapping("/{promoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(@PathVariable long placeId, @PathVariable long promoId) {
        promos.disable(placeId, promoId);
    }
}
