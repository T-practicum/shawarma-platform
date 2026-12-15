package bots.platform;

import bots.web.Failure;
import tools.jackson.databind.JsonNode;

public record OrderUpdate(long id, Status status, String reason) {
    public enum Status {
        CREATED,
        ACCEPTED,
        COOKING,
        READY,
        COMPLETED,
        CANCELLED
    }

    static OrderUpdate read(JsonNode body) {
        long id = body.path("order_id").asLong(0);
        if (id <= 0
                || !body.path("order_id").isIntegralNumber()
                || !body.path("status").isTextual()) throw Failure.unavailable();
        try {
            return new OrderUpdate(
                    id,
                    Status.valueOf(body.path("status").asString()),
                    body.path("cancellation_reason").asString(null));
        } catch (IllegalArgumentException error) {
            throw Failure.unavailable();
        }
    }
}
