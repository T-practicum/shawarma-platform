package shawarma.business.auth.api;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.auth.api.dto.EmployeeLoginRequest;
import shawarma.business.auth.api.dto.TokenResponse;
import shawarma.business.auth.application.EmployeeLoginService;
import shawarma.common.security.JwtTokenIssuer;

@RestController
@RequestMapping("/api/v1/business/auth")
@RequiredArgsConstructor
public class EmployeeAuthController {

	private final EmployeeLoginService loginService;

	@PostMapping("/login")
	@SecurityRequirements
	public TokenResponse login(@Valid @RequestBody EmployeeLoginRequest request) {
		return new TokenResponse(loginService.login(request.username(), request.password()),
				"Bearer", JwtTokenIssuer.LIFETIME_SECONDS);
	}
}
