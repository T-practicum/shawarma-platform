package bots.platform;

import bots.web.Failure;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class PlatformIdentityClient {
    private final PlatformHttp http;

    PlatformIdentityClient(PlatformHttp http) {
        this.http = http;
    }

    public record Session(JsonNode token, String cookie) {}

    public Session session(String subject, String name, String refreshCookie) {
        var call = http.identity.post().uri("/internal/v1/external-auth/" + (name == null ? "session" : "register"));
        if (refreshCookie != null) call.header(HttpHeaders.COOKIE, refreshCookie);
        var result = call.body(
                        name == null ? Map.of("subject", subject) : Map.of("subject", subject, "display_name", name))
                .retrieve()
                .toEntity(JsonNode.class);
        if (result.getBody() == null
                || !result.getBody().hasNonNull("access_token")
                || result.getHeaders().getFirst(HttpHeaders.SET_COOKIE) == null) throw Failure.unavailable();
        return new Session(result.getBody(), result.getHeaders().getFirst(HttpHeaders.SET_COOKIE));
    }

    public long me(String bearer) {
        if (bearer == null || !bearer.startsWith("Bearer ")) throw Failure.unauthorized();
        return user(http.customer
                .get()
                .uri("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .retrieve()
                .body(JsonNode.class));
    }

    public long owner(String subject) {
        return user(http.identity
                .post()
                .uri("/internal/v1/external-auth/owner")
                .body(Map.of("subject", subject))
                .retrieve()
                .body(JsonNode.class));
    }

    private long user(JsonNode body) {
        if (body == null || body.path("user_id").asLong(0) <= 0) throw Failure.unavailable();
        return body.path("user_id").asLong();
    }

    public void link(String subject, String bearer) {
        http.identity
                .post()
                .uri("/internal/v1/external-auth/link")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .body(Map.of("subject", subject))
                .retrieve()
                .toBodilessEntity();
    }
}
