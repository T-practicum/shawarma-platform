package shawarma.business.promo.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.application.ActiveManagerAccess;
import shawarma.business.promo.domain.PlacePromoCode;
import shawarma.business.promo.persistence.PromoManagementRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.pagination.TimeIdCursor;
import shawarma.shared.promo.DiscountType;
import shawarma.shared.promo.PromoCode;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('MANAGER')")
@Transactional
public class PromoManagementService {

    private final ActiveManagerAccess managers;
    private final PromoManagementRepository promos;
    private final Clock clock;

    @Transactional(readOnly = true)
    public Page list(long placeId, int limit, String cursor) {
        managers.check(placeId);
        if (limit < 1 || limit > 100) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "limit должен быть от 1 до 100");
        }

        var before = TimeIdCursor.parse(cursor, "Некорректный курсор промокодов");
        var rows = promos.findPage(placeId, before.createdAt(), before.id(), limit + 1);
        if (rows.size() <= limit) {
            return new Page(rows, null);
        }
        var last = rows.get(limit - 1);
        return new Page(rows.subList(0, limit), last.createdAt() + "/" + last.id());
    }

    public CreatedPromo create(
            long placeId,
            PromoCode code,
            Long userId,
            DiscountType type,
            BigDecimal value,
            Instant start,
            Instant expiry,
            Long maxUses) {
        long employeeId = managers.lock(placeId);
        var startsAt = postgresTime(start);
        var expiresAt = postgresTime(expiry);
        if (startsAt != null && expiresAt != null && !startsAt.isBefore(expiresAt)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Срок действия должен заканчиваться после начала");
        }
        if (type == DiscountType.PERCENT && value.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Процент скидки не может быть больше 100");
        }
        if (userId != null && !promos.lockCustomerReference(userId)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректный идентификатор клиента");
        }
        var createdAt = clock.instant().atOffset(ZoneOffset.UTC);
        long id = promos.insert(placeId, employeeId, code, userId, type, value, startsAt, expiresAt, maxUses, createdAt)
                .orElseThrow(() -> new ApiException(ErrorCode.PROMO_CODE_ALREADY_EXISTS, "Промокод уже существует"));
        return new CreatedPromo(id, code.value());
    }

    public void disable(long placeId, long promoId) {
        managers.lock(placeId);
        if (!promos.lock(placeId, promoId)) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Промокод не найден");
        }
        promos.disable(placeId, promoId, clock.instant().atOffset(ZoneOffset.UTC));
    }

    private static OffsetDateTime postgresTime(Instant time) {
        return time == null ? null : time.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }

    public record CreatedPromo(long id, String code) {}

    public record Page(List<PlacePromoCode> items, String nextCursor) {
        public Page {
            items = List.copyOf(items);
        }
    }
}
