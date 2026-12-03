package shawarma.business.promo.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import shawarma.shared.promo.DiscountType;

public record PlacePromoCode(
        long id,
        String code,
        DiscountType discountType,
        BigDecimal discountValue,
        Long userId,
        OffsetDateTime startsAt,
        OffsetDateTime expiresAt,
        Long maxUses,
        long usedCount,
        OffsetDateTime createdAt,
        OffsetDateTime disabledAt) {}
