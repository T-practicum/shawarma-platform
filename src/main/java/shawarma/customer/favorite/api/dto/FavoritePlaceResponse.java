package shawarma.customer.favorite.api.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.time.LocalTime;
import shawarma.customer.favorite.domain.FavoritePlace;
import shawarma.shared.media.PhotoView;
import shawarma.shared.place.PlaceCoordinates;
import shawarma.shared.place.PlaceStatus;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record FavoritePlaceResponse(
        long id,
        String name,
        String address,
        PlaceStatus status,
        @JsonProperty("paused_until") Instant pausedUntil,

        @JsonProperty("opening_time") @JsonFormat(pattern = "HH:mm")
        LocalTime openingTime,

        @JsonProperty("closing_time") @JsonFormat(pattern = "HH:mm")
        LocalTime closingTime,

        PhotoView photo,
        PlaceCoordinates coordinates) {

    public static FavoritePlaceResponse from(FavoritePlace place) {
        return new FavoritePlaceResponse(
                place.id(),
                place.name(),
                place.address(),
                place.status(),
                place.pausedUntil(),
                place.openingTime(),
                place.closingTime(),
                place.photo(),
                place.coordinates());
    }
}
