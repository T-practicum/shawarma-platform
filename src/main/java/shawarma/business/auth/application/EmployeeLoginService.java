package shawarma.business.auth.application;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.persistence.EmployeeRepository;
import shawarma.common.security.JwtTokenIssuer;

@Service
@RequiredArgsConstructor
public class EmployeeLoginService {

	// Для неизвестного логина тоже выполняем BCrypt-проверку.
	private static final String DUMMY_HASH = "$2a$10$dXJ3SW6G7P50lGmMkkmwe.20cQQubK1S0R7xs8UfKMInuB5gBkrD2";

	private final EmployeeRepository employees;
	private final PasswordEncoder passwords;
	private final JwtTokenIssuer tokens;

	@Transactional(readOnly = true)
	public String login(String username, String password) {
		var employee = employees.findByUsername(username).orElse(null);
		String hash = employee == null ? DUMMY_HASH : employee.getPasswordHash();
		boolean matches = password.getBytes(StandardCharsets.UTF_8).length <= 72 && passwords.matches(password, hash);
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
