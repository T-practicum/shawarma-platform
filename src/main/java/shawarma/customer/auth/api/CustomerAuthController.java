package shawarma.customer.auth.api;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.customer.auth.api.dto.LoginRequest;
import shawarma.customer.auth.api.dto.RegisterRequest;
import shawarma.customer.auth.api.dto.RegisterResponse;
import shawarma.customer.auth.api.dto.TokenResponse;
import shawarma.customer.auth.application.CustomerAuthService;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class CustomerAuthController {

    private final CustomerAuthService auth;

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirements
    public RegisterResponse register(
            @Valid @RequestBody RegisterRequest request) {

        var customer = auth.register(
                request.name(),
                request.phone(),
                request.password());

        return new RegisterResponse(
                customer.userId(),
                customer.name(),
                customer.phone(),
                customer.createdAt());
    }

    @PostMapping("/login")
    @SecurityRequirements
    public TokenResponse login(
            @Valid @RequestBody LoginRequest request) {

        String token = auth.login(request.phone(), request.password());

        return new TokenResponse(
                token,
                "Bearer",
                JwtTokenIssuer.LIFETIME_SECONDS);
    }
}