package shawarma.business.place.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.place.domain.PlaceState;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.metrics.BusinessMetrics;
import shawarma.shared.place.PlaceStatus;

class PlaceServiceTest {

    private final PlaceAccessGuard access = mock(PlaceAccessGuard.class);
    private final PlaceTransactions transactions = mock(PlaceTransactions.class);
    private final BusinessMetrics metrics = new BusinessMetrics(new SimpleMeterRegistry());
    private final PlaceService service = new PlaceService(access, transactions, metrics);

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void invalidPauseDurationDoesNotStartTransaction(int minutes) {
        assertThatThrownBy(() -> service.pause(1, minutes))
                .isInstanceOfSatisfying(
                        ApiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verifyNoInteractions(transactions);
    }

    @Test
    void rejectedPauseIsReportedAfterTransactionReturnsUpdatedState() {
        when(transactions.pause(1L, 10))
                .thenReturn(new PlaceOperationResult(1, PlaceState.scheduled(PlaceStatus.CLOSING_SOON), true));
        assertThatThrownBy(() -> service.pause(1, 10))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PLACE_PAUSE_NOT_ALLOWED));
        verify(transactions).pause(1L, 10);
    }

    @Test
    void foreignPlaceCannotStartPauseOrResumeTransaction() {
        doThrow(new AccessDeniedException("Чужая точка")).when(access).checkAccess(2L);
        assertThatThrownBy(() -> service.pause(2, 10)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.resume(2)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.status(2)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.updateSchedule(2, new PlaceService.ScheduleUpdate(LocalTime.NOON, null)))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(transactions);
    }

    @Test
    void emptyScheduleDoesNotStartTransaction() {
        assertThatThrownBy(() -> service.updateSchedule(1, new PlaceService.ScheduleUpdate(null, null)))
                .isInstanceOfSatisfying(
                        ApiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verifyNoInteractions(transactions);
    }
}
