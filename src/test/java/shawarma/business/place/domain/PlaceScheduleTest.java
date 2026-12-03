package shawarma.business.place.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static shawarma.support.PlaceScheduleExamples.at;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import shawarma.shared.place.PlaceStatus;

class PlaceScheduleTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Yekaterinburg");
    private final PlaceSchedule schedule = new PlaceSchedule(LocalTime.of(10, 0), LocalTime.of(22, 0));

    @ParameterizedTest
    @MethodSource("shawarma.support.PlaceScheduleExamples#boundaries")
    void followsScheduleBoundaries(Instant now, PlaceStatus expected) {
        assertThat(schedule.statusAt(now, ZONE)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "America/New_York", "Asia/Tokyo"})
    void ignoresServerTimeZone(String zone) {
        TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(zone));
            assertThat(schedule.statusAt(at("10:00:00"), ZONE)).isEqualTo(PlaceStatus.OPEN);
            assertThat(schedule.statusAt(at("22:00:00"), ZONE)).isEqualTo(PlaceStatus.CLOSED);
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    void shortScheduleNearMidnightHasNoAcceptanceInterval() {
        var shortSchedule = new PlaceSchedule(LocalTime.of(0, 1), LocalTime.of(0, 10));
        assertThat(shortSchedule.statusAt(at("00:01:00"), ZONE)).isEqualTo(PlaceStatus.CLOSING_SOON);
        assertThat(shortSchedule.statusAt(at("00:10:00"), ZONE)).isEqualTo(PlaceStatus.CLOSED);
    }

    @Test
    void rejectsOvernightAndRoundTheClockSchedules() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new PlaceSchedule(LocalTime.of(22, 0), LocalTime.of(10, 0)));
        assertThatIllegalArgumentException().isThrownBy(() -> new PlaceSchedule(LocalTime.NOON, LocalTime.NOON));
    }

    @Test
    void timedPauseEndsExactlyAtItsDeadline() {
        var paused = new PlaceState(PlaceStatus.PAUSED, at("12:20:00"), at("12:00:00"));
        assertThat(schedule.refresh(paused, at("12:19:59.999999"), ZONE)).isEqualTo(paused);
        assertThat(schedule.refresh(paused, at("12:20:00"), ZONE)).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
    }

    @Test
    void scheduleEndsBothTimedAndIndefinitePauses() {
        for (var paused : new PlaceState[] {
            new PlaceState(PlaceStatus.PAUSED, null, at("12:00:00")),
            new PlaceState(PlaceStatus.PAUSED, at("23:00:00"), at("12:00:00"))
        }) {
            assertThat(schedule.refresh(paused, at("21:45:00"), ZONE)).isEqualTo(paused);
            assertThat(schedule.refresh(paused, at("21:45:00.000001"), ZONE))
                    .isEqualTo(PlaceState.scheduled(PlaceStatus.CLOSING_SOON));
            assertThat(schedule.refresh(paused, at("22:00:00"), ZONE))
                    .isEqualTo(PlaceState.scheduled(PlaceStatus.CLOSED));
        }
    }

    @Test
    void pauseDoesNotSurviveMissedClosingOrUnknownStartDate() {
        for (var paused : new PlaceState[] {
            new PlaceState(PlaceStatus.PAUSED, null, at("12:00:00").minusSeconds(86400)),
            new PlaceState(
                    PlaceStatus.PAUSED,
                    at("12:00:00").plusSeconds(86400),
                    at("12:00:00").minusSeconds(86400)),
            new PlaceState(PlaceStatus.PAUSED, null, null)
        }) {
            assertThat(schedule.refresh(paused, at("12:00:00"), ZONE))
                    .isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
        }
    }

    @Test
    void pauseUsesPlaceCalendarDateAcrossUtcMidnight() {
        var allDaySchedule = new PlaceSchedule(LocalTime.MIDNIGHT, LocalTime.of(23, 59));
        var sameWorkingDay = new PlaceState(PlaceStatus.PAUSED, null, at("04:59:00"));
        assertThat(allDaySchedule.refresh(sameWorkingDay, at("05:01:00"), ZONE)).isEqualTo(sameWorkingDay);

        var previousWorkingDay =
                new PlaceState(PlaceStatus.PAUSED, null, at("23:00:00").minusSeconds(86400));
        assertThat(allDaySchedule.refresh(previousWorkingDay, at("01:00:00"), ZONE))
                .isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
    }

    @Test
    void clearsPauseMetadataOutsidePausedStatus() {
        var stale = new PlaceState(PlaceStatus.CLOSED, at("13:00:00"), at("12:00:00"));
        assertThat(schedule.refresh(stale, at("12:00:00"), ZONE)).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
    }
}
