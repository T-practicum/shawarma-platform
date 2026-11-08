package shawarma.business.auth.application;

import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import shawarma.business.auth.persistence.EmployeeRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.security.JwtTokenIssuer;

@Service
@RequiredArgsConstructor
public class EmployeeLoginService {

	// Для неизвестного логина тоже выполняем проверку по хешу, чтобы затруднить атаки по времени.
	private static final String DUMMY_HASH = "$argon2id$v=19$m=12288,t=3,p=1$EPpf80Zru7NLetfdJRHNxg$ysxl/pXYnsb42ss/r8R5GEaSAOar77a6uikxzAUjv/0";

	private final EmployeeRepository employees;
	private final PasswordEncoder passwords;
	private final JwtTokenIssuer tokens;

	public String login(String username, String password) {
		if (password.codePoints().anyMatch(codePoint ->
				codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE)) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "Пароль содержит некорректную Unicode-последовательность");
		}
		if (password.codePointCount(0, password.length()) > 64) {
			throw new BadCredentialsException("Неверные учётные данные");
		}
		var employee = employees.findByUsername(username).orElse(null);
		String hash = employee == null ? DUMMY_HASH : employee.getPasswordHash();
		boolean matches = passwords.matches(password, hash);
		if (employee == null || !employee.isActive() || !matches) {
			throw new BadCredentialsException("Неверные учётные данные");
		}
		return tokens.issue(employee.getUsername(), Map.of(
				"employee_id", employee.getId(),
				"role", employee.getRole().name(),
				"place_id", employee.getPlaceId(),
				"full_name", employee.getFullName()));
	}
}
