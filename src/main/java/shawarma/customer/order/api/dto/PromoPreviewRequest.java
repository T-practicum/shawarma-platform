package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import shawarma.common.validation.PromoCodeDeserializer;
import shawarma.shared.promo.PromoCode;
import tools.jackson.databind.annotation.JsonDeserialize;

public record PromoPreviewRequest(
        @JsonProperty("promo_code") @NotNull @JsonDeserialize(using = PromoCodeDeserializer.class)
        PromoCode promoCode) {}
