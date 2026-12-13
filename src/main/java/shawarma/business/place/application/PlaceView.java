package shawarma.business.place.application;

import java.time.Instant;
import java.time.LocalTime;
import shawarma.business.place.persistence.PlaceEntity;
import shawarma.shared.media.PhotoView;
import shawarma.shared.place.PlaceCoordinates;
import shawarma.shared.place.PlaceStatus;

public record PlaceView(
        long id,
        String name,
        String address,
        PlaceStatus status,
        Instant pausedUntil,
        LocalTime openingTime,
        LocalTime closingTime,
        PhotoView photo,
        PlaceCoordinates coordinates) {
    static PlaceView from(PlaceEntity place) {
        return new PlaceView(
                place.getId(),
                place.getName(),
                place.getAddress(),
                place.getStatus(),
                place.getPausedUntil(),
                place.getOpeningTime(),
                place.getClosingTime(),
                place.getPhoto() == null ? null : place.getPhoto().publishedPhoto(),
                place.coordinates());
    }
}
