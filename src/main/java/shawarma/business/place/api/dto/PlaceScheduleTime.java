package shawarma.business.place.api.dto;

import java.time.LocalTime;

public final class PlaceScheduleTime {

    public static final String HH_MM_PATTERN = "^([01][0-9]|2[0-3]):[0-5][0-9]$";

    private PlaceScheduleTime() {}

    static LocalTime parse(Object value) {
        if (!(value instanceof String text) || !text.matches(HH_MM_PATTERN)) {
            throw new IllegalArgumentException("Часы задаются строкой в формате HH:mm");
        }
        return LocalTime.parse(text);
    }
}
