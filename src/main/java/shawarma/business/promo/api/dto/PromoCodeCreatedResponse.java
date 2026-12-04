package shawarma.business.promo.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import shawarma.business.promo.application.PromoManagementService.CreatedPromo;

public record PromoCodeCreatedResponse(
        @JsonProperty("promo_code_id") long promoCodeId, String code) {

    public static PromoCodeCreatedResponse from(CreatedPromo promo) {
        return new PromoCodeCreatedResponse(promo.id(), promo.code());
    }
}
