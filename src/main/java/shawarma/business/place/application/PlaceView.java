package shawarma.business.place.application;

import java.time.Instant;
import java.time.LocalTime;
import shawarma.business.place.persistence.PlaceEntity;
import shawarma.shared.place.PlaceStatus;

public record PlaceView(long id, String name, String address, PlaceStatus status, Instant pausedUntil,
		LocalTime openingTime, LocalTime closingTime) {
	static PlaceView from(PlaceEntity place) {
		return new PlaceView(place.getId(), place.getName(), place.getAddress(), place.getStatus(),
				place.getPausedUntil(), place.getOpeningTime(), place.getClosingTime());
	}
}
