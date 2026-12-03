package shawarma.business.promo.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.persistence.EmployeeRepository;
import shawarma.business.promo.persistence.PromoManagementRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.shared.promo.DiscountType;
import shawarma.shared.promo.PromoCode;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('MANAGER')")
@Transactional
public class PromoManagementService {

    private final PlaceAccessGuard access;
    private final EmployeeRepository employees;
    private final PromoManagementRepository promos;
    private final Clock clock;

    public CreatedPromo create(long placeId, PromoCode code, Long userId,
                               DiscountType type, BigDecimal value, Instant start, Instant expiry, Long maxUses) {
        long employeeId = checkManager(placeId);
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
        long id = promos.insert(placeId, employeeId, code, userId, type, value, startsAt,
                        expiresAt, maxUses, createdAt)
                .orElseThrow(() -> new ApiException(ErrorCode.PROMO_CODE_ALREADY_EXISTS, "Промокод уже существует"));
        return new CreatedPromo(id, code.value());
    }

    public void disable(long placeId, long promoId) {
        checkManager(placeId);
        if (!promos.lock(placeId, promoId)) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Промокод не найден");
        }
        promos.disable(placeId, promoId, clock.instant().atOffset(ZoneOffset.UTC));
    }

    private long checkManager(long placeId) {
        access.checkAccess(placeId);
        long employeeId = access.currentEmployee().employeeId();
        var actor = employees.findByIdForShare(employeeId)
                .filter(employee -> employee.isActive())
                .orElseThrow(() -> new ApiException(ErrorCode.AUTHENTICATION_FAILED, "Учётная запись сотрудника недоступна"));
        if (actor.getRole() != EmployeeRole.MANAGER || actor.getPlaceId() != placeId) {
            throw new AccessDeniedException("Управление промокодами доступно только менеджеру своей точки");
        }
        return employeeId;
    }

    private static OffsetDateTime postgresTime(Instant time) {
        return time == null ? null : time.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }

    public record CreatedPromo(long id, String code) {}
}
