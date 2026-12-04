package shawarma.business.place.domain;

import java.time.Instant;
import shawarma.shared.place.PlaceStatus;

/** Хранит статус и метки паузы вместе; по дате начала отличаем сегодняшнюю паузу от вчерашней. */
public record PlaceState(PlaceStatus status, Instant pausedUntil, Instant pauseStartedAt) {

    public static PlaceState scheduled(PlaceStatus status) {
        return new PlaceState(status, null, null);
    }
}
