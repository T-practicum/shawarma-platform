package shawarma.business.place.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import shawarma.business.place.application.PlaceOperationResult;
import shawarma.shared.place.PlaceStatus;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record PlaceStatusResponse(@JsonProperty("place_id") long placeId, PlaceStatus status,
		@JsonProperty("paused_until") @Schema(nullable = true) Instant pausedUntil) {

	public static PlaceStatusResponse from(PlaceOperationResult result) {
		return new PlaceStatusResponse(result.placeId(), result.state().status(), result.state().pausedUntil());
	}
}
