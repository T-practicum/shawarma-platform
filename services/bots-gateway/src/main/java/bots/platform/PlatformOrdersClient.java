package bots.platform;

import bots.web.Failure;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class PlatformOrdersClient {
    private final PlatformHttp http;

    PlatformOrdersClient(PlatformHttp http) {
        this.http = http;
    }

    public record OrderKey(long orderId, long userId) {}

    public OrderUpdate order(long id, String bearer) {
        if (id <= 0) throw Failure.invalid();
        if (bearer == null) throw Failure.unauthorized();
        var order = http.customer
                .get()
                .uri("/api/v1/orders/{id}", id)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .retrieve()
                .body(JsonNode.class);
        if (order == null) throw Failure.unavailable();
        var parsed = OrderUpdate.read(order);
        if (parsed.id() != id) throw Failure.unavailable();
        return parsed;
    }

    public record OrderEvent(String id, OrderUpdate order) {}

    public record EventPage(String nextCursor, boolean hasMore, List<OrderEvent> events) {}

    public EventPage events(String cursor) {
        var request = http.events.get();
        var page = (cursor == null
                        ? request.uri("/internal/v1/order-events")
                        : request.uri("/internal/v1/order-events?cursor={cursor}&limit=100", cursor))
                .retrieve()
                .body(JsonNode.class);
        if (page == null
                || !page.path("events").isArray()
                || !page.path("has_more").isBoolean()
                || page.path("next_cursor").asString("").isBlank()) throw Failure.unavailable();
        String nextCursor = page.path("next_cursor").asString();
        boolean hasMore = page.path("has_more").asBoolean();
        if (hasMore && nextCursor.equals(cursor)) throw Failure.unavailable();
        var events = page.path("events")
                .valueStream()
                .map(event -> {
                    String id = event.path("event_id").asString("");
                    if (!event.path("event_id").isTextual() || id.isBlank()) throw Failure.unavailable();
                    return new OrderEvent(id, OrderUpdate.read(event));
                })
                .toList();
        return new EventPage(nextCursor, hasMore, events);
    }

    public List<OrderUpdate> statuses(List<OrderKey> orders) {
        var keys = orders.stream()
                .map(order -> Map.of("order_id", order.orderId(), "user_id", order.userId()))
                .toList();
        var result = http.events
                .post()
                .uri("/internal/v1/order-statuses")
                .body(Map.of("orders", keys))
                .retrieve()
                .body(JsonNode.class);
        if (result == null || !result.isArray()) throw Failure.unavailable();
        return result.valueStream().map(OrderUpdate::read).toList();
    }
}
