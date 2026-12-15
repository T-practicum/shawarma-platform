package shawarma.business.kitchen.application;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Positive;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.kitchen.persistence.OrderStatusEventRepository;
import shawarma.business.kitchen.persistence.OrderStatusEventRepository.Event;
import shawarma.business.kitchen.persistence.OrderStatusEventRepository.Position;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;

@Service
@RequiredArgsConstructor
public class OrderEventService {

    private static final String START = "0";

    private final OrderStatusEventRepository events;

    public record Key(
            @Positive @JsonProperty("order_id") long orderId,
            @Positive @JsonProperty("user_id") long userId) {}

    public record Snapshot(
            @JsonProperty("order_id") long orderId,
            OrderStatus status,
            @JsonProperty("cancellation_reason") CancellationReason cancellationReason) {}

    public List<Snapshot> statuses(List<Key> orders) {
        var requested = Set.copyOf(orders);
        var ids = requested.stream().map(Key::orderId).collect(Collectors.toSet());
        return events.statuses(ids).stream()
                .filter(row -> requested.contains(new Key(row.orderId(), row.userId())))
                .map(row -> new Snapshot(row.orderId(), row.status(), row.reason()))
                .toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page read(String cursor, int limit) {
        if (cursor == null) {
            return new Page(
                    List.of(),
                    events.latestPosition().map(OrderEventService::encode).orElse(START),
                    false);
        }

        long position = START.equals(cursor) ? 0 : validatePosition(cursor);
        var rows = events.findAfter(position, limit + 1);
        var page = rows.subList(0, Math.min(rows.size(), limit));
        return new Page(page, page.isEmpty() ? cursor : encode(page.getLast().position()), rows.size() > limit);
    }

    private long validatePosition(String cursor) {
        String[] parts = cursor.split(":", 2);
        long number = parseNumber(parts[0]);
        UUID identity = parts.length == 2 ? parseIdentity(parts[1]) : null;

        var stored = events.findPosition(number);
        if (stored.isPresent() && stored.orElseThrow().identity().equals(identity)) {
            return number;
        }
        if (number > events.latestPosition().map(Position::number).orElse(0L)) {
            throw new ApiException(ErrorCode.ORDER_EVENT_CURSOR_AHEAD, "Курсор опережает журнал событий");
        }
        throw new ApiException(ErrorCode.ORDER_EVENT_CURSOR_STALE, "Курсор относится к другой версии журнала событий");
    }

    private static long parseNumber(String number) {
        if (!number.matches("[1-9][0-9]{0,18}")) {
            throw invalidCursor();
        }
        try {
            return Long.parseLong(number);
        } catch (NumberFormatException exception) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректный курсор событий", exception);
        }
    }

    private static UUID parseIdentity(String identity) {
        try {
            UUID uuid = UUID.fromString(identity);
            if (uuid.toString().equals(identity)) {
                return uuid;
            }
        } catch (IllegalArgumentException exception) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректный курсор событий", exception);
        }
        throw invalidCursor();
    }

    private static String encode(Position position) {
        return position.number() + ":" + position.identity();
    }

    private static ApiException invalidCursor() {
        return new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректный курсор событий");
    }

    public record Page(List<Event> events, String nextCursor, boolean hasMore) {
        public Page {
            events = List.copyOf(events);
        }
    }
}
