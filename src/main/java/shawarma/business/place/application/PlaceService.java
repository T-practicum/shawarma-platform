package shawarma.business.place.application;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

/** Проверяет права менеджера и выполняет команды; об отказе сообщает после сохранения актуального статуса. */
@Service
@RequiredArgsConstructor
public class PlaceService {

	private final PlaceAccessGuard access;
	private final PlaceTransactions transactions;

	@PreAuthorize("hasRole('MANAGER')")
	public PlaceOperationResult pause(long placeId, Integer minutes) {
		access.checkAccess(placeId);
		if (minutes != null && minutes < 1) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "Длительность паузы должна быть положительной");
		}
		PlaceOperationResult result = transactions.pause(placeId, minutes);
		if (result.pauseRejected()) {
			throw new ApiException(ErrorCode.PLACE_PAUSE_NOT_ALLOWED, "Пауза допустима только в интервале приёма из OPEN");
		}
		return result;
	}

	@PreAuthorize("hasRole('MANAGER')")
	public PlaceOperationResult resume(long placeId) {
		access.checkAccess(placeId);
		return transactions.resume(placeId);
	}
}
