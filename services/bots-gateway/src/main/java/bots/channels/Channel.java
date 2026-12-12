package bots.channels;

import bots.web.Failure;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

public interface Channel {
    enum Provider {
        TELEGRAM,
        MAX;

        public String prefix() {
            return name().toLowerCase(Locale.ROOT) + ":";
        }

        public static Provider fromSubject(String subject) {
            for (Provider provider : values()) {
                if (subject.startsWith(provider.prefix())) return provider;
            }
            throw new IllegalArgumentException("Unknown messenger provider");
        }
    }

    record Identity(String subject, String name, String writableChat, long observedAt) {}

    enum Reply {
        START,
        MENU,
        ORDERS,
        HELP
    }

    record Update(String key, String subject, String chat, long timestamp, boolean available, Reply reply) {}

    record Message(String text, Long orderId, Reply reply) {}

    enum DeliveryState {
        PENDING,
        SENT,
        BLOCKED,
        CANCELLED,
        FAILED
    }

    record Result(DeliveryState state, long retrySeconds) {
        public static Result retry(long seconds) {
            return new Result(DeliveryState.PENDING, seconds);
        }

        public static Result rateLimited(RestClientResponseException error, long seconds) {
            var headers = error.getResponseHeaders();
            String delay = headers == null ? null : headers.getFirst("Retry-After");
            long minimum = delay != null && delay.matches("[0-9]{1,8}") ? Long.parseLong(delay) : 0;
            return retry(Math.max(minimum, seconds));
        }
    }

    static void checkSecret(String header, String secret) {
        if (header == null
                || !MessageDigest.isEqual(
                        header.getBytes(StandardCharsets.UTF_8), secret.getBytes(StandardCharsets.UTF_8)))
            throw new Failure(403, "ACCESS_DENIED");
    }

    Provider provider();

    String launchUrl(String payload);

    Identity verify(String raw);

    Update parse(String secret, JsonNode body);

    Result send(String chat, Message message);
}
