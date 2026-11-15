package shawarma.business.place.api.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import tools.jackson.databind.annotation.JsonDeserialize;

/** Необязательная длительность паузы; отсутствие поля и его null означают паузу без срока. */
public record PlacePauseRequest(@JsonProperty("pause_minutes") @Schema(nullable = true) @Min(1)
		@JsonDeserialize(using = PauseMinutesDeserializer.class) Integer pauseMinutes) {

	/** Опечатка в имени поля не должна превращать запрос в паузу без срока. */
	@JsonAnySetter
	public void rejectUnknownField(String name, Object value) {
		throw new IllegalArgumentException("Допустимо только поле pause_minutes");
	}
}
