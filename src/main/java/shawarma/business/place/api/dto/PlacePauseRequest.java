package shawarma.business.place.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;

/** Необязательная длительность паузы; отсутствие поля и его null означают паузу без срока. */
public record PlacePauseRequest(
        @JsonProperty("pause_minutes") @Min(1) Integer pauseMinutes) {}
