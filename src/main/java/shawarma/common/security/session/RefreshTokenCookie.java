package shawarma.common.security.session;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.security.JwtTokenIssuer;

@Component
public class RefreshTokenCookie {

    private final boolean secure;

    public RefreshTokenCookie(@Value("${security.refresh.cookie-secure:true}") boolean secure) {
        this.secure = secure;
    }

    public void requireAuthRequest(HttpServletRequest request) {
        // Произвольный заголовок браузер отправляет cross-origin только после разрешённого CORS preflight.
        if (!"1".equals(request.getHeader("X-Auth-Request"))) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "Для этой операции требуется X-Auth-Request");
        }
    }

    public String read(HttpServletRequest request, RefreshScope scope) {
        var cookie = WebUtils.getCookie(request, name(scope));
        return cookie == null ? null : cookie.getValue();
    }

    public AccessTokenResponse issue(
            HttpServletResponse response, RefreshScope scope, RefreshSessionService.Tokens tokens) {
        // Cookie хранится с точностью до секунд. Точный срок проверяется по записи в БД.
        write(
                response,
                scope,
                tokens.refreshToken(),
                Math.max(1, tokens.refreshMaxAge().getSeconds()));
        return new AccessTokenResponse(tokens.accessToken(), "Bearer", JwtTokenIssuer.LIFETIME_SECONDS);
    }

    public AccessTokenResponse refreshed(
            HttpServletResponse response, RefreshScope scope, Optional<RefreshSessionService.Tokens> tokens) {
        if (tokens.isEmpty()) {
            clear(response, scope);
            throw new ApiException(ErrorCode.AUTHENTICATION_FAILED, "Сессия завершилась. Войдите снова");
        }
        return issue(response, scope, tokens.orElseThrow());
    }

    public void clear(HttpServletResponse response, RefreshScope scope) {
        write(response, scope, "", 0);
    }

    private void write(HttpServletResponse response, RefreshScope scope, String value, long maxAgeSeconds) {
        var cookie = ResponseCookie.from(name(scope), value)
                .httpOnly(true)
                .secure(secure)
                .sameSite("Strict")
                .path("/")
                .maxAge(maxAgeSeconds)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    private String name(RefreshScope scope) {
        String name = scope == RefreshScope.CUSTOMER ? "shawarma_customer_refresh" : "shawarma_employee_refresh";
        return secure ? "__Host-" + name : name;
    }
}
