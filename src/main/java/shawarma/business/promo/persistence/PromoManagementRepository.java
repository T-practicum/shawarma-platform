package shawarma.business.promo.persistence;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.business.promo.domain.ManagedPromoCode;
import shawarma.shared.promo.DiscountType;
import shawarma.shared.promo.PromoCode;

@Repository
@RequiredArgsConstructor
public class PromoManagementRepository {

    private static final String PLACE_ID = "placeId";

    private final JdbcClient jdbc;

    public List<ManagedPromoCode> findPage(Long placeId, OffsetDateTime beforeTime, long beforeId, int limit) {
        return jdbc.sql("""
                SELECT id, code, discount_type, discount_value, user_id, starts_at, expires_at,
                       max_uses, once_per_user, used_count, created_at, disabled_at
                FROM promo_codes
                WHERE place_id IS NOT DISTINCT FROM :placeId
                  AND (CAST(:beforeTime AS timestamptz) IS NULL OR (created_at, id) < (:beforeTime, :beforeId))
                ORDER BY created_at DESC, id DESC
                LIMIT :limit
                """)
                .param(PLACE_ID, placeId, Types.BIGINT)
                .param("beforeTime", beforeTime, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("beforeId", beforeId)
                .param("limit", limit)
                .query((row, rowNumber) -> new ManagedPromoCode(
                        row.getLong("id"),
                        row.getString("code"),
                        DiscountType.valueOf(row.getString("discount_type")),
                        row.getBigDecimal("discount_value"),
                        row.getObject("user_id", Long.class),
                        row.getObject("starts_at", OffsetDateTime.class),
                        row.getObject("expires_at", OffsetDateTime.class),
                        row.getObject("max_uses", Long.class),
                        row.getBoolean("once_per_user"),
                        row.getLong("used_count"),
                        row.getObject("created_at", OffsetDateTime.class),
                        row.getObject("disabled_at", OffsetDateTime.class)))
                .list();
    }

    public boolean lockCustomerReference(long userId) {
        return jdbc.sql("SELECT id FROM users WHERE id = :userId FOR KEY SHARE")
                .param("userId", userId)
                .query(Long.class)
                .optional()
                .isPresent();
    }

    public Optional<Long> insert(
            Long placeId,
            Long employeeId,
            PromoCode code,
            Long userId,
            DiscountType discountType,
            BigDecimal discountValue,
            OffsetDateTime startsAt,
            OffsetDateTime expiresAt,
            Long maxUses,
            boolean oncePerUser,
            OffsetDateTime createdAt) {
        return jdbc.sql("""
                INSERT INTO promo_codes (code, place_id, created_by_employee_id, user_id, discount_type,
                                         discount_value, starts_at, expires_at, max_uses, once_per_user, created_at)
                VALUES (:code, :placeId, :employeeId, :userId, :type, :value, :startsAt, :expiresAt, :maxUses,
                        :oncePerUser, :createdAt)
                ON CONFLICT ON CONSTRAINT uq_promo_codes_code DO NOTHING
                RETURNING id
                """)
                .param("code", code.value())
                .param(PLACE_ID, placeId, Types.BIGINT)
                .param("employeeId", employeeId, Types.BIGINT)
                .param("userId", userId, Types.BIGINT)
                .param("type", discountType.name())
                .param("value", discountValue)
                .param("startsAt", startsAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("expiresAt", expiresAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("maxUses", maxUses, Types.BIGINT)
                .param("oncePerUser", oncePerUser)
                .param("createdAt", createdAt)
                .query(Long.class)
                .optional();
    }

    public boolean lock(Long placeId, long promoId) {
        return jdbc.sql("""
                SELECT id FROM promo_codes WHERE id = :id AND place_id IS NOT DISTINCT FROM :placeId FOR NO KEY UPDATE
                """)
                .param("id", promoId)
                .param(PLACE_ID, placeId, Types.BIGINT)
                .query(Long.class)
                .optional()
                .isPresent();
    }

    public void disable(Long placeId, long promoId, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE promo_codes SET disabled_at = :now
                WHERE id = :id AND place_id IS NOT DISTINCT FROM :placeId AND disabled_at IS NULL
                """)
                .param("id", promoId)
                .param(PLACE_ID, placeId, Types.BIGINT)
                .param("now", now)
                .update();
    }
}
