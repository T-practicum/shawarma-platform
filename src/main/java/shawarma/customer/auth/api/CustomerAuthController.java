package shawarma.customer.auth.api;

import static shawarma.common.security.session.RefreshScope.CUSTOMER;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shawarma.common.security.session.AccessTokenResponse;
import shawarma.common.security.session.RefreshSessionService;
import shawarma.common.security.session.RefreshTokenCookie;
import shawarma.customer.auth.api.dto.LoginRequest;
import shawarma.customer.auth.api.dto.RegisterRequest;
import shawarma.customer.auth.api.dto.RegisterResponse;
import shawarma.customer.auth.application.CustomerAuthService;
import shawarma.customer.auth.security.CustomerPrincipal;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class CustomerAuthController {

    private final CustomerAuthService auth;
    private final RefreshTokenCookie cookies;
    private final RefreshSessionService sessions;

    @GetMapping("/me")
    public Map<String, Long> me(@AuthenticationPrincipal CustomerPrincipal customer) {
        return Map.of("user_id", customer.userId());
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterResponse register(@Valid @RequestBody RegisterRequest request) {

        var customer = auth.register(request.name(), request.phone(), request.password());

        return new RegisterResponse(customer.userId(), customer.name(), customer.phone(), customer.createdAt());
    }

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public AccessTokenResponse login(
            @Valid @RequestBody LoginRequest credentials, HttpServletRequest request, HttpServletResponse response) {
        var tokens = auth.login(credentials.phone(), credentials.password(), cookies.read(request, CUSTOMER));
        return cookies.issue(response, CUSTOMER, tokens);
    }

    @PostMapping("/refresh")
    public AccessTokenResponse refresh(HttpServletRequest request, HttpServletResponse response) {
        cookies.requireAuthRequest(request);
        return cookies.refreshed(response, CUSTOMER, auth.refresh(cookies.read(request, CUSTOMER)));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        cookies.requireAuthRequest(request);
        sessions.revoke(CUSTOMER, cookies.read(request, CUSTOMER));
        cookies.clear(response, CUSTOMER);
    }
}
