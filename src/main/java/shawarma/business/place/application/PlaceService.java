package shawarma.business.place.application;

import static shawarma.common.security.AdminSecurityConfiguration.REQUIRE_ADMIN;

import java.time.LocalTime;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.metrics.BusinessMetrics;
import shawarma.common.validation.TextValidation;
import shawarma.shared.place.PlaceCoordinates;

/** Проверяет доступ к операциям с точками и выполняет команды. */
@Service
@RequiredArgsConstructor
public class PlaceService {

    private static final String MANAGER_ACCESS = "hasRole('MANAGER')";

    private final PlaceAccessGuard access;
    private final PlaceTransactions transactions;
    private final BusinessMetrics metrics;

    public record ScheduleUpdate(LocalTime openingTime, LocalTime closingTime) {}

    @PreAuthorize(REQUIRE_ADMIN)
    public PlaceView createAsAdmin(String name, String address, LocalTime openingTime, LocalTime closingTime) {
        TextValidation.validateNonBlankDatabaseText(name, 150);
        TextValidation.validateNonBlankDatabaseText(address, 255);
        if (openingTime == null || closingTime == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Укажите время открытия и закрытия");
        }
        return transactions.create(name, address, openingTime, closingTime);
    }

    @PreAuthorize(MANAGER_ACCESS)
    public PlaceView status(long placeId) {
        access.checkAccess(placeId);
        return transactions.status(placeId);
    }

    @PreAuthorize(MANAGER_ACCESS)
    public PlaceView updateSchedule(long placeId, ScheduleUpdate update) {
        access.checkAccess(placeId);
        if (update.openingTime() == null && update.closingTime() == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Передайте хотя бы одно поле расписания");
        }
        return transactions.updateSchedule(placeId, update);
    }

    @PreAuthorize(MANAGER_ACCESS)
    public PlaceView updateCoordinates(long placeId, PlaceCoordinates coordinates, PlaceCoordinates expected) {
        access.checkAccess(placeId);
        return transactions.updateCoordinates(placeId, coordinates, expected);
    }

    @PreAuthorize(MANAGER_ACCESS)
    public PlaceOperationResult pause(long placeId, Integer minutes) {
        access.checkAccess(placeId);
        if (minutes != null && minutes < 1) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Длительность паузы должна быть положительной");
        }
        PlaceOperationResult result = transactions.pause(placeId, minutes);
        if (result.pauseRejected()) {
            throw new ApiException(
                    ErrorCode.PLACE_PAUSE_NOT_ALLOWED, "Пауза допустима только в интервале приёма из OPEN");
        }
        metrics.recordPlacePaused(placeId);
        return result;
    }

    @PreAuthorize(MANAGER_ACCESS)
    public PlaceOperationResult resume(long placeId) {
        access.checkAccess(placeId);
        PlaceOperationResult result = transactions.resume(placeId);
        metrics.recordPlaceResumed(placeId);
        return result;
    }
}
