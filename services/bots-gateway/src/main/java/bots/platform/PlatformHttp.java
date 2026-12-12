package bots.platform;

import bots.web.Failure;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

@Component
class PlatformHttp {
    private static final Logger LOG = LoggerFactory.getLogger(PlatformHttp.class);
    private static final String TECHNICAL = "X-Integration-Token";
    private final ObjectMapper json;
    final RestClient customer;
    final RestClient identity;
    final RestClient events;

    PlatformHttp(
            RestClient.Builder builder,
            @Value("${platform.url}") String url,
            @Value("${platform.identity}") String identityToken,
            @Value("${platform.events}") String eventsToken,
            ObjectMapper json) {
        if (identityToken.isBlank() || eventsToken.isBlank() || identityToken.equals(eventsToken))
            throw new IllegalArgumentException("Для платформы нужны два разных технических секрета");
        this.json = json;
        var platform = builder.clone()
                .baseUrl(url)
                .defaultStatusHandler(status -> !status.is2xxSuccessful(), this::handleError);
        customer = platform.build();
        identity = platform.clone().defaultHeader(TECHNICAL, identityToken).build();
        events = platform.clone().defaultHeader(TECHNICAL, eventsToken).build();
    }

    private void handleError(HttpRequest request, ClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();
        String path = request.getURI().getPath();
        if (status == 401 && "Bearer".equals(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE))) {
            throw Failure.unauthorized();
        }
        if (status == 404 && path.startsWith("/api/v1/orders/")) throw Failure.missing();
        if (status == 409 || status == 404) {
            String code = json.readTree(response.getBody()).path("code").asString("");
            if (status == 404 && code.equals("EXTERNAL_IDENTITY_NOT_LINKED")) throw new Failure(404, code);
            if (status == 409 && code.equals("EXTERNAL_IDENTITY_CONFLICT")) {
                throw new Failure(409, "MESSENGER_IDENTITY_CONFLICT");
            }
            if (status == 409 && (code.equals("ORDER_EVENT_CURSOR_STALE") || code.equals("ORDER_EVENT_CURSOR_AHEAD"))) {
                throw new Failure(409, code);
            }
        }
        if (status == 403 && path.startsWith("/api/")) throw new Failure(403, "ACCESS_DENIED");
        if (status == 401 || status == 403) {
            LOG.error("Platform rejected integration credential for {} ({})", path, status);
        }
        throw Failure.unavailable();
    }
}
