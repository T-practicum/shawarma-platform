package shawarma.business.place.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static shawarma.support.PlaceScheduleExamples.at;

import java.time.Clock;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;
import shawarma.business.auth.application.ActiveManagerAccess;
import shawarma.business.place.application.PlaceService.ScheduleUpdate;
import shawarma.business.place.domain.PlaceState;
import shawarma.business.place.persistence.PlaceEntity;
import shawarma.business.place.persistence.PlaceRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.shared.place.PlaceStatus;

final class PlaceTransactionsTest {

    private final PlaceRepository places = mock(PlaceRepository.class);
    private final Clock clock = mock(Clock.class);
    private final PlaceTransactions transactions =
            new PlaceTransactions(places, clock, ZoneId.of("Asia/Yekaterinburg"), mock(ActiveManagerAccess.class));
    private final PlaceEntity place = BeanUtils.instantiateClass(PlaceEntity.class);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(place, "id", 1L);
        ReflectionTestUtils.setField(place, "name", "Шаурма");
        ReflectionTestUtils.setField(place, "openingTime", LocalTime.of(10, 0));
        ReflectionTestUtils.setField(place, "closingTime", LocalTime.of(22, 0));
        place.applyState(PlaceState.scheduled(PlaceStatus.OPEN));
        when(places.findByIdForUpdate(1L)).thenReturn(Optional.of(place));
        when(clock.instant()).thenReturn(at("12:00:00"));
    }

    @Test
    void statusRefreshesExpiredPauseAfterLocking() {
        place.applyState(new PlaceState(PlaceStatus.PAUSED, at("12:00:00"), at("11:00:00")));
        var view = transactions.status(1);
        assertThat(view.status()).isEqualTo(PlaceStatus.OPEN);
        assertThat(view.pausedUntil()).isNull();
        assertThat(place.getPauseStartedAt()).isNull();
        var order = inOrder(places, clock);
        order.verify(places).findByIdForUpdate(1L);
        order.verify(clock).instant();
        order.verifyNoMoreInteractions();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "13:00:00")
    void activePauseIsPreservedWithItsOriginalDeadline(String deadline) {
        var paused = new PlaceState(PlaceStatus.PAUSED, deadline == null ? null : at(deadline), at("11:00:00"));
        place.applyState(paused);
        transactions.updateSchedule(1, new ScheduleUpdate(null, LocalTime.of(23, 0)));
        assertThat(place.state()).isEqualTo(paused);
        assertThat(place.getOpeningTime()).isEqualTo(LocalTime.of(10, 0));
        assertThat(place.getClosingTime()).isEqualTo(LocalTime.of(23, 0));
        var order = inOrder(places, clock);
        order.verify(places).findByIdForUpdate(1L);
        order.verify(clock).instant();
        order.verifyNoMoreInteractions();
    }

    @ParameterizedTest
    @ValueSource(strings = {"12:15:00.000001", "22:00:00"})
    void extendingScheduleDoesNotRestorePauseEndedByPreviousHours(String time) {
        ReflectionTestUtils.setField(place, "closingTime", LocalTime.of(12, 30));
        place.applyState(new PlaceState(PlaceStatus.PAUSED, null, at("11:00:00")));
        when(clock.instant()).thenReturn(at(time));
        transactions.updateSchedule(1, new ScheduleUpdate(null, LocalTime.of(23, 0)));
        assertThat(place.state()).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
    }

    @Test
    void extendingScheduleDoesNotRestoreExpiredOrPreviousDayPause() {
        for (var paused : new PlaceState[] {
            new PlaceState(PlaceStatus.PAUSED, at("12:00:00"), at("11:00:00")),
            new PlaceState(PlaceStatus.PAUSED, null, at("11:00:00").minusSeconds(86400)),
            new PlaceState(PlaceStatus.PAUSED, at("13:00:00"), at("11:00:00").minusSeconds(86400))
        }) {
            place.applyState(paused);
            transactions.updateSchedule(1, new ScheduleUpdate(null, LocalTime.of(23, 0)));
            assertThat(place.state()).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
        }
    }

    @Test
    void newHoursEndPauseOutsideAcceptanceInterval() {
        place.applyState(new PlaceState(PlaceStatus.PAUSED, at("13:00:00"), at("11:00:00")));
        transactions.updateSchedule(1, new ScheduleUpdate(null, LocalTime.of(12, 10)));
        assertThat(place.state()).isEqualTo(PlaceState.scheduled(PlaceStatus.CLOSING_SOON));
    }

    @Test
    void invalidResultingScheduleDoesNotChangeHoursOrState() {
        var paused = new PlaceState(PlaceStatus.PAUSED, at("11:59:00"), at("11:00:00"));
        place.applyState(paused);
        assertThatThrownBy(() -> transactions.updateSchedule(1, new ScheduleUpdate(LocalTime.of(22, 0), null)))
                .isInstanceOfSatisfying(
                        ApiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        assertThat(place.state()).isEqualTo(paused);
        assertThat(place.getOpeningTime()).isEqualTo(LocalTime.of(10, 0));
        assertThat(place.getClosingTime()).isEqualTo(LocalTime.of(22, 0));
        verifyNoInteractions(clock);
    }
}
