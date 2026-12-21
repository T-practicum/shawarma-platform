package shawarma.customer.auth.api;

import static shawarma.common.security.session.RefreshScope.CUSTOMER;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.security.IntegrationSecurityConfiguration;
import shawarma.common.security.session.AccessTokenResponse;
import shawarma.common.security.session.RefreshTokenCookie;
import shawarma.common.validation.TextValidation;
import shawarma.customer.auth.application.ExternalAuthService;
import shawarma.customer.auth.security.CustomerPrincipal;
import tools.jackson.databind.node.ObjectNode;

@RestController
@RequestMapping(path = "/internal/v1/external-auth", consumes = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class ExternalAuthController {

    private static final String DISPLAY_NAME = "display_name";

    private final ExternalAuthService auth;
    private final RefreshTokenCookie cookies;

    @PostMapping("/owner")
    public Map<String, Long> owner(
            @RequestAttribute(IntegrationSecurityConfiguration.ISSUER_ATTRIBUTE) String issuer,
            @RequestBody ObjectNode body) {
        return Map.of("user_id", auth.owner(issuer, subject(body, false)));
    }

    @PostMapping("/session")
    public AccessTokenResponse session(
            @RequestAttribute(IntegrationSecurityConfiguration.ISSUER_ATTRIBUTE) String issuer,
            @RequestBody ObjectNode body,
            HttpServletRequest request,
            HttpServletResponse response) {
        var session = auth.session(issuer, subject(body, false), cookies.read(request, CUSTOMER));
        return cookies.issue(response, CUSTOMER, session);
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AccessTokenResponse register(
            @RequestAttribute(IntegrationSecurityConfiguration.ISSUER_ATTRIBUTE) String issuer,
            @RequestBody ObjectNode body,
            HttpServletRequest request,
            HttpServletResponse response) {
        String subject = subject(body, true);
        var displayName = body.get(DISPLAY_NAME);
        String name =
                displayName == null || displayName.isNull() ? "Покупатель" : requiredText(body, DISPLAY_NAME, 100);
        var session = auth.register(issuer, subject, name, cookies.read(request, CUSTOMER));
        return cookies.issue(response, CUSTOMER, session);
    }

    @PostMapping("/link")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void link(
            @RequestAttribute(IntegrationSecurityConfiguration.ISSUER_ATTRIBUTE) String issuer,
            @AuthenticationPrincipal CustomerPrincipal customer,
            @RequestBody ObjectNode body) {
        auth.link(issuer, subject(body, false), customer.userId());
    }

    private static String subject(ObjectNode body, boolean registration) {
        int allowedFields = registration && body.get(DISPLAY_NAME) != null ? 2 : 1;
        if (body.size() != allowedFields) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Неизвестные или отсутствующие поля запроса");
        }
        return requiredText(body, "subject", 255);
    }

    private static String requiredText(ObjectNode body, String field, int maxLength) {
        var value = body.path(field);
        if (!value.isTextual()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректное поле " + field);
        }
        String text = value.asString();
        TextValidation.validateNonBlankDatabaseText(text, maxLength);
        return text;
    }
}
