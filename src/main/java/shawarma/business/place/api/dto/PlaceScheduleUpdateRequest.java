package shawarma.business.place.api.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.constraints.AssertTrue;
import java.time.LocalTime;
import shawarma.business.place.application.PlaceService.ScheduleUpdate;

public class PlaceScheduleUpdateRequest {

    private static final String TIME_PATTERN = "^([01][0-9]|2[0-3]):[0-5][0-9]$";
    private LocalTime openingTime;
    private LocalTime closingTime;

    @JsonSetter(value = "opening_time", nulls = Nulls.FAIL)
    public void setOpeningTime(Object value) {
        openingTime = parseTime(value);
    }

    @JsonSetter(value = "closing_time", nulls = Nulls.FAIL)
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
