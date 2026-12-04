package shawarma.business.place.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.place.application.PlaceService.ScheduleUpdate;
import shawarma.business.place.domain.PlaceSchedule;
import shawarma.business.place.domain.PlaceState;
import shawarma.business.place.persistence.PlaceEntity;
import shawarma.business.place.persistence.PlaceRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.shared.place.PlaceStatus;

/** Сохраняет новые точки и обновляет существующие под блокировкой. */
@Service
@RequiredArgsConstructor
public class PlaceTransactions {

    private final PlaceRepository places;
    private final Clock clock;
    private final ZoneId placeZoneId;

    @Transactional
    PlaceView create(String name, String address, LocalTime openingTime, LocalTime closingTime) {
        PlaceSchedule schedule = validatedSchedule(openingTime, closingTime);
        Instant now = clock.instant();
        var place = new PlaceEntity(name, address, schedule, schedule.statusAt(now, placeZoneId), now);
        return PlaceView.from(places.save(place));
    }

    // Статус и расписание откатываются вместе с внешней операцией.
    @Transactional
    public PlaceView status(long placeId) {
        PlaceEntity place = lock(placeId);
        place.applyState(place.schedule().refresh(place.state(), clock.instant(), placeZoneId));
        return PlaceView.from(place);
    }

    @Transactional
    public PlaceView updateSchedule(long placeId, ScheduleUpdate update) {
        PlaceEntity place = lock(placeId);
        var opening = update.openingTime() != null ? update.openingTime() : place.getOpeningTime();
        var closing = update.closingTime() != null ? update.closingTime() : place.getClosingTime();
        PlaceSchedule schedule = validatedSchedule(opening, closing);
        Instant now = clock.instant();
        // Сначала снимаем паузу, завершившуюся по прежнему расписанию, чтобы новые часы её не восстановили.
        PlaceState state = place.schedule().refresh(place.state(), now, placeZoneId);
        place.applySchedule(schedule);
        place.applyState(schedule.refresh(state, now, placeZoneId));
        return PlaceView.from(place);
    }

    // Результат фиксируется до преобразования отказа команды в HTTP-ошибку.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PlaceOperationResult pause(long placeId, Integer minutes) {
        PlaceEntity place = lock(placeId);
        Instant now = clock.instant();
        PlaceState state = place.schedule().refresh(place.state(), now, placeZoneId);
        boolean rejected = state.status() != PlaceStatus.OPEN;
        if (!rejected) {
            state = new PlaceState(
                    PlaceStatus.PAUSED,
                    minutes == null ? null : now.plus(minutes.longValue(), ChronoUnit.MINUTES),
                    now);
        }
        place.applyState(state);
        return new PlaceOperationResult(placeId, state, rejected);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PlaceOperationResult resume(long placeId) {
        PlaceEntity place = lock(placeId);
        PlaceState state = PlaceState.scheduled(place.schedule().statusAt(clock.instant(), placeZoneId));
        place.applyState(state);
        return new PlaceOperationResult(placeId, state, false);
    }

    @Transactional(readOnly = true)
    public List<Long> placeIds() {
        return places.findAllIds();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void refresh(long placeId) {
        places.findByIdForUpdateSkipLocked(placeId)
                .ifPresent(place ->
                        place.applyState(place.schedule().refresh(place.state(), clock.instant(), placeZoneId)));
    }

    private PlaceEntity lock(long placeId) {
        return places.findByIdForUpdate(placeId)
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Точка не найдена"));
    }

    private static PlaceSchedule validatedSchedule(LocalTime openingTime, LocalTime closingTime) {
        try {
            return new PlaceSchedule(openingTime, closingTime);
        } catch (IllegalArgumentException exception) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, exception.getMessage(), exception);
        }
    }
}
