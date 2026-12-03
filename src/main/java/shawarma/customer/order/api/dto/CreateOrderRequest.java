package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import shawarma.common.validation.PromoCodeDeserializer;
import shawarma.shared.order.OrderType;
import shawarma.shared.promo.PromoCode;
import tools.jackson.databind.annotation.JsonDeserialize;

public record CreateOrderRequest(
        @JsonProperty("order_type") OrderType orderType,

        @JsonProperty("promo_code") @JsonDeserialize(using = PromoCodeDeserializer.class)
        PromoCode promoCode) {}
