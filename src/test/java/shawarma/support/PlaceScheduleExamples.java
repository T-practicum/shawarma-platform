package shawarma.support;

import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.params.provider.Arguments;
import shawarma.shared.place.PlaceStatus;

/** Общие границы для расписания 10:00–22:00 по времени Уфы. */
public final class PlaceScheduleExamples {

    private PlaceScheduleExamples() {}

    public static Stream<Arguments> boundaries() {
        return Stream.of(
                Arguments.of(at("09:59:59"), PlaceStatus.CLOSED),
                Arguments.of(at("10:00:00"), PlaceStatus.OPEN),
                Arguments.of(at("21:45:00"), PlaceStatus.OPEN),
                Arguments.of(at("21:45:00.000001"), PlaceStatus.CLOSING_SOON),
                Arguments.of(at("21:45:01"), PlaceStatus.CLOSING_SOON),
                Arguments.of(at("21:59:59.999999"), PlaceStatus.CLOSING_SOON),
                Arguments.of(at("22:00:00"), PlaceStatus.CLOSED),
                Arguments.of(at("23:59:59"), PlaceStatus.CLOSED));
    }

    public static Instant at(String time) {
        return java.time.OffsetDateTime.parse("2026-11-07T" + time + "+05:00").toInstant();
    }
}
