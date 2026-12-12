package shawarma.business.kitchen.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.kitchen.application.OrderEventService;
import shawarma.business.kitchen.application.OrderEventService.Key;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;

@RestController
@RequiredArgsConstructor
public class OrderEventController {

    private final OrderEventService events;

    @PostMapping("/internal/v1/order-statuses")
    public List<OrderEventService.Snapshot> statuses(@Valid @RequestBody Selection selection) {
        return events.statuses(selection.orders());
    }

    public record Selection(@NotEmpty @Size(max = 100) List<@Valid Key> orders) {
        public Selection {
            orders = orders == null || orders.stream().anyMatch(Objects::isNull) ? List.of() : List.copyOf(orders);
        }
    }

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
