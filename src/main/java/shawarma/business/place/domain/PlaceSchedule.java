package shawarma.business.place.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Objects;
import shawarma.shared.place.PlaceStatus;

/** Определяет статус по расписанию и снимает паузу, если истёк её срок или закончился приём заказов. */
public record PlaceSchedule(LocalTime openingTime, LocalTime closingTime) {

    private static final Duration ORDER_BUFFER = Duration.ofMinutes(15);

    public PlaceSchedule {
        Objects.requireNonNull(openingTime);
        Objects.requireNonNull(closingTime);
        if (!openingTime.isBefore(closingTime)) {
            throw new IllegalArgumentException("Открытие должно быть раньше закрытия в пределах одного дня");
        }
    }

    public PlaceStatus statusAt(Instant now, ZoneId zone) {
        LocalTime time = now.atZone(zone).toLocalTime();
        if (time.isBefore(openingTime) || !time.isBefore(closingTime)) {
            return PlaceStatus.CLOSED;
        }
        return Duration.between(time, closingTime).compareTo(ORDER_BUFFER) < 0
                ? PlaceStatus.CLOSING_SOON
                : PlaceStatus.OPEN;
    }

    public PlaceState refresh(PlaceState state, Instant now, ZoneId zone) {
        PlaceStatus scheduled = statusAt(now, zone);
        boolean sameDay = state.pauseStartedAt() != null
                && !state.pauseStartedAt().isAfter(now)
                && state.pauseStartedAt()
                        .atZone(zone)
                        .toLocalDate()
                        .equals(now.atZone(zone).toLocalDate());
        boolean notExpired = state.pausedUntil() == null || now.isBefore(state.pausedUntil());
        if (scheduled == PlaceStatus.OPEN && state.status() == PlaceStatus.PAUSED && sameDay && notExpired) {
            return state;
        }
        return PlaceState.scheduled(scheduled);
    }
}
