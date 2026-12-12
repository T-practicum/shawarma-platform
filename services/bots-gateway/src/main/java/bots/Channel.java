package bots;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

interface Channel {
    enum Provider {
        TELEGRAM,
        MAX;

        String prefix() {
            return name().toLowerCase(Locale.ROOT) + ":";
        }

        static Provider fromSubject(String subject) {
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
        static Result retry(long seconds) {
            return new Result(DeliveryState.PENDING, seconds);
        }

        static Result rateLimited(RestClientResponseException error, long seconds) {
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

@Component
record Channels(List<Channel> enabled) {
    Channels {
        if (enabled.isEmpty()) throw new IllegalArgumentException("Включите хотя бы один канал");
    }

    Channel require(Channel.Provider provider) {
        if (provider == null) throw Failure.invalid();
        return enabled.stream()
                .filter(channel -> channel.provider() == provider)
                .findFirst()
                .orElseThrow(Failure::missing);
    }

    Channel forSubject(String subject) {
        return enabled.stream()
                .filter(channel -> subject.startsWith(channel.provider().prefix()))
                .findFirst()
                .orElseThrow(Failure::missing);
    }
}
