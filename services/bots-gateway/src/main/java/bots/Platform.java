package bots;

import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

@Component
class Platform {
    private static final Logger LOG = LoggerFactory.getLogger(Platform.class);
    private static final String TECHNICAL = "X-Integration-Token";
    private final RestClient client;
    private final String identityToken;
    private final String eventsToken;

    Platform(
            RestClient.Builder builder,
            @Value("${platform.url}") String url,
            @Value("${platform.identity}") String identityToken,
            @Value("${platform.events}") String eventsToken,
            tools.jackson.databind.ObjectMapper json) {
        if (identityToken.isBlank() || eventsToken.isBlank() || identityToken.equals(eventsToken))
            throw new IllegalArgumentException("Для платформы нужны два разных технических секрета");
        this.identityToken = identityToken;
        this.eventsToken = eventsToken;
        client = builder.clone()
                .baseUrl(url)
                .defaultStatusHandler(status -> !status.is2xxSuccessful(), (request, response) -> {
                    int status = response.getStatusCode().value();
                    if (status == 401 && "Bearer".equals(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)))
                        throw Failure.unauthorized();
                    if (status == 404 && request.getURI().getPath().startsWith("/api/v1/orders/"))
                        throw Failure.missing();
                    if (status == 409 || status == 404) {
                        JsonNode body = json.readTree(response.getBody());
                        String code = body.path("code").asString("");
                        if (status == 404 && code.equals("EXTERNAL_IDENTITY_NOT_LINKED")) throw new Failure(404, code);
                        if (status == 409 && code.equals("EXTERNAL_IDENTITY_CONFLICT"))
                            throw new Failure(409, "MESSENGER_IDENTITY_CONFLICT");
                        if (status == 409
                                && (code.equals("ORDER_EVENT_CURSOR_STALE") || code.equals("ORDER_EVENT_CURSOR_AHEAD")))
                            throw new Failure(409, code);
                    }
                    if (status == 403 && request.getURI().getPath().startsWith("/api/"))
                        throw new Failure(403, "ACCESS_DENIED");
                    if (status == 401 || status == 403)
                        LOG.error(
                                "Platform rejected integration credential for {} ({})",
                                request.getURI().getPath(),
                                status);
                    throw Failure.unavailable();
                })
                .build();
    }

    ResponseEntity<JsonNode> session(String subject, String name, String refreshCookie) {
        var call = client.post()
                .uri("/internal/v1/external-auth/" + (name == null ? "session" : "register"))
                .header(TECHNICAL, identityToken);
        if (refreshCookie != null) call.header(HttpHeaders.COOKIE, refreshCookie);
        var result = call.body(
                        name == null ? Map.of("subject", subject) : Map.of("subject", subject, "display_name", name))
                .retrieve()
                .toEntity(JsonNode.class);
        if (result.getBody() == null
                || !result.getBody().hasNonNull("access_token")
                || result.getHeaders().getFirst(HttpHeaders.SET_COOKIE) == null) throw Failure.unavailable();
        return result;
    }

    long me(String bearer) {
        if (bearer == null || !bearer.startsWith("Bearer ")) throw Failure.unauthorized();
        return user(client.get()
                .uri("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .retrieve()
                .body(JsonNode.class));
    }

    long owner(String subject) {
        return user(client.post()
                .uri("/internal/v1/external-auth/owner")
                .header(TECHNICAL, identityToken)
                .body(Map.of("subject", subject))
                .retrieve()
                .body(JsonNode.class));
    }

    private long user(JsonNode body) {
        if (body == null || body.path("user_id").asLong(0) <= 0) throw Failure.unavailable();
        return body.path("user_id").asLong();
    }

    void link(String subject, String bearer) {
        client.post()
                .uri("/internal/v1/external-auth/link")
                .header(TECHNICAL, identityToken)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .body(Map.of("subject", subject))
                .retrieve()
                .toBodilessEntity();
    }

    OrderUpdate order(long id, String bearer) {
        if (id <= 0) throw Failure.invalid();
        if (bearer == null) throw Failure.unauthorized();
        var order = client.get()
                .uri("/api/v1/orders/{id}", id)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .retrieve()
                .body(JsonNode.class);
        if (order == null) throw Failure.unavailable();
        var parsed = OrderUpdate.read(order);
        if (parsed.id() != id) throw Failure.unavailable();
        return parsed;
    }

    record OrderEvent(String id, OrderUpdate order) {}

    record EventPage(String nextCursor, boolean hasMore, List<OrderEvent> events) {}

    EventPage events(String cursor) {
        var request = client.get();
        var page = (cursor == null
                        ? request.uri("/internal/v1/order-events")
                        : request.uri("/internal/v1/order-events?cursor={cursor}&limit=100", cursor))
                .header(TECHNICAL, eventsToken)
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

    List<OrderUpdate> statuses(List<Orders.Subscriber> orders) {
        var keys = orders.stream()
                .map(order -> Map.of("order_id", order.orderId(), "user_id", order.userId()))
                .toList();
        var result = client.post()
                .uri("/internal/v1/order-statuses")
                .header(TECHNICAL, eventsToken)
                .body(Map.of("orders", keys))
                .retrieve()
                .body(JsonNode.class);
        if (result == null || !result.isArray()) throw Failure.unavailable();
        return result.valueStream().map(OrderUpdate::read).toList();
    }
}
