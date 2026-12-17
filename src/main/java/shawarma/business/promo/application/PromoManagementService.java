package shawarma.business.promo.application;

import static shawarma.common.security.AdminSecurityConfiguration.REQUIRE_ADMIN;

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
import shawarma.business.promo.domain.ManagedPromoCode;
import shawarma.business.promo.persistence.PromoManagementRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.pagination.TimeIdCursor;
import shawarma.shared.promo.DiscountType;
import shawarma.shared.promo.PromoCode;

@Service
@RequiredArgsConstructor
@Transactional
public class PromoManagementService {

    private static final String REQUIRE_MANAGER = "hasRole('MANAGER')";

    private final ActiveManagerAccess managers;
    private final PromoManagementRepository promos;
    private final Clock clock;

    @PreAuthorize(REQUIRE_MANAGER)
    @Transactional(readOnly = true)
    public Page list(long placeId, int limit, String cursor) {
        managers.check(placeId);
        return listByPlace(placeId, limit, cursor);
    }

    @PreAuthorize(REQUIRE_ADMIN)
    @Transactional(readOnly = true)
    public Page listGlobal(int limit, String cursor) {
        return listByPlace(null, limit, cursor);
    }

    @PreAuthorize(REQUIRE_MANAGER)
    public CreatedPromo create(long placeId, CreatePromo request) {
        long employeeId = managers.lock(placeId);
        return insert(placeId, employeeId, request);
    }

    @PreAuthorize(REQUIRE_ADMIN)
    public CreatedPromo createGlobal(CreatePromo request) {
        return insert(null, null, request);
    }

    @PreAuthorize(REQUIRE_MANAGER)
    public void disable(long placeId, long promoId) {
        managers.lock(placeId);
        disableByPlace(placeId, promoId);
    }

    @PreAuthorize(REQUIRE_ADMIN)
    public void disableGlobal(long promoId) {
        disableByPlace(null, promoId);
    }

    private Page listByPlace(Long placeId, int limit, String cursor) {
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

    private CreatedPromo insert(Long placeId, Long employeeId, CreatePromo request) {
        var startsAt = postgresTime(request.startsAt());
        var expiresAt = postgresTime(request.expiresAt());
        if (startsAt != null && expiresAt != null && !startsAt.isBefore(expiresAt)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Срок действия должен заканчиваться после начала");
        }
        if (request.discountType() == DiscountType.PERCENT
                && request.discountValue().compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Процент скидки не может быть больше 100");
        }
        if (request.userId() != null && !promos.lockCustomerReference(request.userId())) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректный идентификатор клиента");
        }
        var createdAt = clock.instant().atOffset(ZoneOffset.UTC);
        long id = promos.insert(
                        placeId,
                        employeeId,
                        request.code(),
                        request.userId(),
                        request.discountType(),
                        request.discountValue(),
                        startsAt,
                        expiresAt,
                        request.maxUses(),
                        request.oncePerUser(),
                        createdAt)
                .orElseThrow(() -> new ApiException(ErrorCode.PROMO_CODE_ALREADY_EXISTS, "Промокод уже существует"));
        return new CreatedPromo(id, request.code().value());
    }

    private void disableByPlace(Long placeId, long promoId) {
        if (!promos.lock(placeId, promoId)) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Промокод не найден");
        }
        promos.disable(placeId, promoId, clock.instant().atOffset(ZoneOffset.UTC));
    }

    private static OffsetDateTime postgresTime(Instant time) {
        return time == null ? null : time.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }

    public record CreatePromo(
            PromoCode code,
            Long userId,
            DiscountType discountType,
            BigDecimal discountValue,
            Instant startsAt,
            Instant expiresAt,
            Long maxUses,
            boolean oncePerUser) {}

    public record CreatedPromo(long id, String code) {}

    public record Page(List<ManagedPromoCode> items, String nextCursor) {
        public Page {
            items = List.copyOf(items);
        }
    }
}
