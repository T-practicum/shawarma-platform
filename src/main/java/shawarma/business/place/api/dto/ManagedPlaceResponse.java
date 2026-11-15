package shawarma.business.place.api.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalTime;
import shawarma.business.place.application.PlaceView;
import shawarma.shared.place.PlaceStatus;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ManagedPlaceResponse(@JsonProperty("place_id") long placeId, String name, PlaceStatus status,
		@JsonProperty("paused_until") @Schema(nullable = true) Instant pausedUntil,
		@JsonProperty("opening_time") @JsonFormat(pattern = "HH:mm") LocalTime openingTime,
		@JsonProperty("closing_time") @JsonFormat(pattern = "HH:mm") LocalTime closingTime) {

	public static ManagedPlaceResponse from(PlaceView place) {
		return new ManagedPlaceResponse(place.id(), place.name(), place.status(), place.pausedUntil(),
				place.openingTime(), place.closingTime());
	}
}
