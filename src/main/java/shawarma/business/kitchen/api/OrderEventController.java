package shawarma.business.kitchen.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.kitchen.application.OrderEventService;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;

@RestController
@RequiredArgsConstructor
public class OrderEventController {

    private final OrderEventService events;

    @GetMapping("/internal/v1/order-events")
    public Page read(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
        var page = events.read(cursor, limit);
        var items = page.events().stream()
                .map(event -> new Event(
                        event.position().identity().toString(),
                        "order.status_changed",
                        event.orderId(),
                        event.status(),
                        event.occurredAt(),
                        event.reason()))
                .toList();
        return new Page(items, page.nextCursor(), page.hasMore());
    }

    public record Page(
            List<Event> events,
            @JsonProperty("next_cursor") String nextCursor,
            @JsonProperty("has_more") boolean hasMore) {

        public Page {
            events = List.copyOf(events);
        }
    }

    public record Event(
            @JsonProperty("event_id") String eventId,
            String type,
            @JsonProperty("order_id") long orderId,
            OrderStatus status,
            @JsonProperty("occurred_at") Instant occurredAt,

            @JsonProperty("cancellation_reason") @JsonInclude(JsonInclude.Include.NON_NULL)
            CancellationReason cancellationReason) {}
}
