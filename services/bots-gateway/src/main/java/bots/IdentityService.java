package bots;

import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
record IdentityService(Platform platform, Routes routes, Tickets tickets) {
    record Session(JsonNode token, String cookie) {}

    record Exchange(Object body, String cookie) {}

    Exchange exchange(Tickets.Identity identity, String refreshCookie) {
        try {
            var session = open(identity.subject(), null, refreshCookie);
            return new Exchange(Map.of("state", "AUTHENTICATED", "session", session.token()), session.cookie());
        } catch (Failure failure) {
            if (!"EXTERNAL_IDENTITY_NOT_LINKED".equals(failure.code)) throw failure;
            String ticket = OneTimeCodes.opaque();
            tickets.issue(OneTimeCodes.digest(ticket), identity);
            return new Exchange(Map.of("state", "ACCOUNT_REQUIRED", "miniapp_ticket", ticket, "expires_in", 300), null);
        }
    }

    Session register(String digest, String refreshCookie) {
        return tickets.redeem(digest, Tickets.Operation.REGISTER, null, claim -> {
            var identity = claim.identity();
            if (claim.retry()) {
                try {
                    return open(identity.subject(), null, refreshCookie);
                } catch (Failure failure) {
                    if (!"EXTERNAL_IDENTITY_NOT_LINKED".equals(failure.code)) throw failure;
                }
            }
            return open(identity.subject(), identity.name(), refreshCookie);
        });
    }

    void link(String digest, String bearer) {
        long user = platform.me(bearer);
        tickets.redeem(digest, Tickets.Operation.LINK, user, claim -> {
            link(claim.identity().subject(), user, bearer);
            return null;
        });
    }

    void link(String subject, long user, String bearer) {
        platform.link(subject, bearer);
        routes.link(subject, user);
    }

    private Session open(String subject, String name, String refreshCookie) {
        var result = platform.session(subject, name, refreshCookie);
        JsonNode token = result.getBody();
        routes.link(subject, platform.me("Bearer " + token.path("access_token").asString()));
        return new Session(token, result.getHeaders().getFirst(HttpHeaders.SET_COOKIE));
    }
}
