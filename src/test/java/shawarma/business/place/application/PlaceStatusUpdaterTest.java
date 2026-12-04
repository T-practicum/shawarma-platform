package shawarma.business.place.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;

class PlaceStatusUpdaterTest {

    @Test
    void failureOfOnePlaceDoesNotStopOtherPlacesOrNextPass() {
        var transactions = mock(PlaceTransactions.class);
        when(transactions.placeIds()).thenReturn(List.of(1L, 2L, 3L));
        doThrow(new IllegalStateException("Ошибка обновления точки"))
                .when(transactions)
                .refresh(2L);
        var updater = new PlaceStatusUpdater(transactions);

        assertThatCode(updater::refreshAll).doesNotThrowAnyException();
        assertThatCode(updater::refreshAll).doesNotThrowAnyException();

        verify(transactions, times(2)).refresh(1L);
        verify(transactions, times(2)).refresh(2L);
        verify(transactions, times(2)).refresh(3L);
    }
}
