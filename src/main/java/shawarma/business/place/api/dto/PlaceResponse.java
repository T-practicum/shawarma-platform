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
public record PlaceResponse(long id, String name, String address, PlaceStatus status,
		@JsonProperty("paused_until") @Schema(nullable = true) Instant pausedUntil,
		@JsonProperty("opening_time") @JsonFormat(pattern = "HH:mm") LocalTime openingTime,
		@JsonProperty("closing_time") @JsonFormat(pattern = "HH:mm") LocalTime closingTime) {
	public static PlaceResponse from(PlaceView place) {
		return new PlaceResponse(place.id(), place.name(), place.address(), place.status(), place.pausedUntil(),
				place.openingTime(), place.closingTime());
	}
}
