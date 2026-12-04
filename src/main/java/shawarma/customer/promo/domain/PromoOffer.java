package shawarma.customer.promo.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import shawarma.shared.promo.DiscountType;

public record PromoOffer(
        long id,
        Long placeId,
        Long userId,
        DiscountType discountType,
        BigDecimal discountValue,
        Instant startsAt,
        Instant expiresAt,
        Long maxUses,
        long usedCount,
        Instant disabledAt) {

    public boolean appliesTo(long customerId, long orderPlaceId, Instant now) {
        return disabledAt == null
                && (placeId == null || placeId == orderPlaceId)
                && (userId == null || userId == customerId)
                && (startsAt == null || !now.isBefore(startsAt))
                && (expiresAt == null || now.isBefore(expiresAt))
                && (maxUses == null || usedCount < maxUses);
    }

    public BigDecimal discountOn(BigDecimal subtotal) {
        return switch (discountType) {
            case FIXED -> discountValue.setScale(2).min(subtotal);
            case PERCENT -> subtotal.multiply(discountValue).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
        };
    }
}
