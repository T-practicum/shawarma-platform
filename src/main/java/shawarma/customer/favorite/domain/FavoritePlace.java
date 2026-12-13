package shawarma.customer.favorite.domain;

import java.time.Instant;
import java.time.LocalTime;
import shawarma.shared.media.PhotoView;
import shawarma.shared.place.PlaceCoordinates;
import shawarma.shared.place.PlaceStatus;

public record FavoritePlace(
        long id,
        String name,
        String address,
        PlaceStatus status,
        Instant pausedUntil,
        LocalTime openingTime,
        LocalTime closingTime,
        PhotoView photo,
        PlaceCoordinates coordinates) {}
