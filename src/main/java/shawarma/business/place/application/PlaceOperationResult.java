package shawarma.business.place.application;

import shawarma.business.place.domain.PlaceState;

/** Передаёт результат команды без исключения, чтобы обновление статуса сохранилось даже при отказе в паузе. */
public record PlaceOperationResult(long placeId, PlaceState state, boolean pauseRejected) {
}
