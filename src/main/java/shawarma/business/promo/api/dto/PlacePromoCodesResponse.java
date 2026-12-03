package shawarma.business.promo.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import shawarma.business.promo.application.PromoManagementService.Page;
import shawarma.business.promo.domain.PlacePromoCode;
import shawarma.shared.promo.DiscountType;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record PlacePromoCodesResponse(
        List<PlacePromoCodeResponse> items,
        @JsonProperty("next_cursor") String nextCursor) {

    public PlacePromoCodesResponse {
        items = List.copyOf(items);
    }

    public static PlacePromoCodesResponse from(Page page) {
        return new PlacePromoCodesResponse(
                page.items().stream().map(PlacePromoCodeResponse::from).toList(), page.nextCursor());
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record PlacePromoCodeResponse(
            @JsonProperty("promo_code_id") long promoCodeId,
            String code,
            @JsonProperty("discount_type") DiscountType discountType,
            @JsonProperty("discount_value") BigDecimal discountValue,
            @JsonProperty("user_id") Long userId,
            @JsonProperty("starts_at") OffsetDateTime startsAt,
            @JsonProperty("expires_at") OffsetDateTime expiresAt,
            @JsonProperty("max_uses") Long maxUses,
            @JsonProperty("used_count") long usedCount,
            @JsonProperty("created_at") OffsetDateTime createdAt,
            @JsonProperty("disabled_at") OffsetDateTime disabledAt) {

        private static PlacePromoCodeResponse from(PlacePromoCode promo) {
            return new PlacePromoCodeResponse(
                    promo.id(),
                    promo.code(),
                    promo.discountType(),
                    promo.discountValue(),
                    promo.userId(),
                    promo.startsAt(),
                    promo.expiresAt(),
                    promo.maxUses(),
                    promo.usedCount(),
                    promo.createdAt(),
                    promo.disabledAt());
        }
    }
}
