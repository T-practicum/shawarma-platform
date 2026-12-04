package shawarma.business.place.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import shawarma.shared.place.PlaceCoordinates;

public record PlaceCoordinatesUpdateRequest(
        @JsonProperty(required = true) PlaceCoordinates coordinates,

        @JsonProperty(value = "expected_coordinates", required = true)
        PlaceCoordinates expectedCoordinates) {}
