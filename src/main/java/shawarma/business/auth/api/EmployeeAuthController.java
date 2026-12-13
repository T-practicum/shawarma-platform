package shawarma.business.auth.api;

import static shawarma.common.security.session.RefreshScope.EMPLOYEE;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.auth.api.dto.EmployeeLoginRequest;
import shawarma.business.auth.api.dto.EmployeeResponse;
import shawarma.business.auth.application.EmployeeLoginService;
import shawarma.business.auth.application.EmployeeService;
import shawarma.common.security.session.AccessTokenResponse;
import shawarma.common.security.session.RefreshSessionService;
import shawarma.common.security.session.RefreshTokenCookie;

@RestController
@RequestMapping("/api/v1/business/auth")
@RequiredArgsConstructor
public class EmployeeAuthController {

    private final EmployeeLoginService loginService;
    private final EmployeeService employees;
    private final RefreshTokenCookie cookies;
    private final RefreshSessionService sessions;

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public AccessTokenResponse login(
            @Valid @RequestBody EmployeeLoginRequest credentials,
            HttpServletRequest request,
            HttpServletResponse response) {
        var tokens =
                loginService.login(credentials.username(), credentials.password(), cookies.read(request, EMPLOYEE));
        return cookies.issue(response, EMPLOYEE, tokens);
    }

    @PostMapping("/refresh")
    public AccessTokenResponse refresh(HttpServletRequest request, HttpServletResponse response) {
        cookies.requireAuthRequest(request);
        return cookies.refreshed(response, EMPLOYEE, loginService.refresh(cookies.read(request, EMPLOYEE)));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        cookies.requireAuthRequest(request);
        sessions.revoke(EMPLOYEE, cookies.read(request, EMPLOYEE));
        cookies.clear(response, EMPLOYEE);
    }

    @GetMapping("/me")
    public EmployeeResponse current() {
        return EmployeeResponse.from(employees.current());
    }
}
