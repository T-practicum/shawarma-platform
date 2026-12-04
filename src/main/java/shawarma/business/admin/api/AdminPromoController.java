package shawarma.business.admin.api;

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
@RequestMapping("/api/v1/admin/promo-codes")
public class AdminPromoController {

    private final PromoManagementService promos;

    @GetMapping
    public PromoCodesResponse list(
            @RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) String cursor) {
        return PromoCodesResponse.from(promos.listGlobal(limit, cursor));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PromoCodeCreatedResponse create(@Valid @RequestBody PromoCodeCreateRequest request) {
        return PromoCodeCreatedResponse.from(promos.createGlobal(request.toCommand()));
    }

    @DeleteMapping("/{promoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(@PathVariable long promoId) {
        promos.disableGlobal(promoId);
    }
}
