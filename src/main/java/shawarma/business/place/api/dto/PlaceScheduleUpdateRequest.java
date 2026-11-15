package shawarma.business.place.api.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import java.time.LocalTime;
import shawarma.business.place.application.PlaceService.ScheduleUpdate;

@Schema(minProperties = 1, additionalProperties = Schema.AdditionalPropertiesValue.FALSE,
		description = "Хотя бы одно поле расписания. Пропущенные часы сохраняются; null запрещён.")
public class PlaceScheduleUpdateRequest {

	private static final String TIME_PATTERN = "^([01][0-9]|2[0-3]):[0-5][0-9]$";
	private LocalTime openingTime;
	private LocalTime closingTime;

	@JsonSetter(value = "opening_time", nulls = Nulls.FAIL)
	@Schema(type = "string", minLength = 5, maxLength = 5, pattern = TIME_PATTERN, example = "10:00")
	public void setOpeningTime(Object value) {
		openingTime = parseTime(value);
	}

	@JsonSetter(value = "closing_time", nulls = Nulls.FAIL)
	@Schema(type = "string", minLength = 5, maxLength = 5, pattern = TIME_PATTERN, example = "22:00")
	public void setClosingTime(Object value) {
		closingTime = parseTime(value);
	}

	@JsonAnySetter
	public void rejectUnknownField(String name, Object value) {
		throw new IllegalArgumentException("Неизвестное поле расписания: " + name);
	}

	@JsonIgnore
	@AssertTrue(message = "Передайте хотя бы одно поле расписания")
	public boolean isNotEmpty() {
		return openingTime != null || closingTime != null;
	}

	public ScheduleUpdate toUpdate() {
		return new ScheduleUpdate(openingTime, closingTime);
	}

	private static LocalTime parseTime(Object value) {
		if (!(value instanceof String text) || !text.matches(TIME_PATTERN)) {
			throw new IllegalArgumentException("Часы задаются строкой в формате HH:mm");
		}
		return LocalTime.parse(text);
	}
}
