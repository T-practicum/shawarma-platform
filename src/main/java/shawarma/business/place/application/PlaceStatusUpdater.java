package shawarma.business.place.application;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Пересчитывает точки по очереди; занятые строки пропускает, а ошибка одной точки не останавливает остальные. */
@Service
@RequiredArgsConstructor
@Slf4j
public class PlaceStatusUpdater {

    private final PlaceTransactions transactions;

    @SuppressWarnings("PMD.AvoidCatchingGenericException") // Сбой отдельной транзакции изолирован на границе задачи.
    public void refreshAll() {
        for (long placeId : transactions.placeIds()) {
            try {
                transactions.refresh(placeId);
            } catch (RuntimeException exception) {
                // Ошибка одной точки не мешает обновлению остальных и следующей попытке.
                log.error("Не удалось обновить статус точки {}", placeId, exception);
            }
        }
    }
}
