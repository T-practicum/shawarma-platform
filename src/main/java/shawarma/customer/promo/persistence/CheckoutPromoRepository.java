package shawarma.customer.promo.persistence;

import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.customer.promo.domain.PromoOffer;
import shawarma.shared.promo.DiscountType;
import shawarma.shared.promo.PromoCode;

@Repository
@RequiredArgsConstructor
public class CheckoutPromoRepository {

    private final JdbcClient jdbc;

    public Optional<PromoOffer> findForCustomer(PromoCode code, long userId, boolean lock) {
        return jdbc.sql("""
                SELECT id, place_id, user_id, discount_type, discount_value,
                       starts_at, expires_at, max_uses, used_count, disabled_at
                FROM promo_codes p
                WHERE code = :code
                  AND (NOT p.once_per_user OR NOT EXISTS (
                      SELECT 1 FROM orders o WHERE o.user_id = :userId AND o.promo_code_id = p.id
                  ))
                """ + (lock ? "FOR NO KEY UPDATE OF p" : ""))
                .param("code", code.value())
                .param("userId", userId)
                .query((row, index) -> {
                    var startsAt = row.getObject("starts_at", OffsetDateTime.class);
                    var expiresAt = row.getObject("expires_at", OffsetDateTime.class);
                    var disabledAt = row.getObject("disabled_at", OffsetDateTime.class);
                    return new PromoOffer(
                            row.getLong("id"),
                            row.getObject("place_id", Long.class),
                            row.getObject("user_id", Long.class),
                            DiscountType.valueOf(row.getString("discount_type")),
                            row.getBigDecimal("discount_value"),
                            startsAt == null ? null : startsAt.toInstant(),
                            expiresAt == null ? null : expiresAt.toInstant(),
                            row.getObject("max_uses", Long.class),
                            row.getLong("used_count"),
                            disabledAt == null ? null : disabledAt.toInstant());
                })
                .optional();
    }

    /** Вызывается после проверки промокода под блокировкой в транзакции оформления. */
    public void incrementUses(long promoId) {
        jdbc.sql("UPDATE promo_codes SET used_count = used_count + 1 WHERE id = :id")
                .param("id", promoId)
                .update();
    }
}
