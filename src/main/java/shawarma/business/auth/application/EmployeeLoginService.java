package shawarma.business.auth.application;

import static shawarma.common.security.session.RefreshScope.EMPLOYEE;

import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import shawarma.business.auth.persistence.EmployeeEntity;
import shawarma.business.auth.persistence.EmployeeRepository;
import shawarma.common.metrics.BusinessMetrics;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.common.security.session.RefreshSessionService;
import shawarma.common.validation.TextValidation;

@Service
@RequiredArgsConstructor
public class EmployeeLoginService {

    private static final int MAX_PASSWORD_CODE_POINTS = 64;

    // Для неизвестного логина тоже выполняем проверку по хешу, чтобы затруднить атаки по времени.
    private static final String DUMMY_HASH =
            "$argon2id$v=19$m=12288,t=3,p=1$EPpf80Zru7NLetfdJRHNxg$ysxl/pXYnsb42ss/r8R5GEaSAOar77a6uikxzAUjv/0";

    private final EmployeeRepository employees;
    private final PasswordEncoder passwords;
    private final JwtTokenIssuer tokens;
    private final RefreshSessionService sessions;
    private final BusinessMetrics metrics;
    private final TransactionTemplate transactions;

    public RefreshSessionService.Tokens login(String username, String password, String previousToken) {
        TextValidation.validateDatabaseText(username);
        TextValidation.validateUnicode(password);
        if (password.codePointCount(0, password.length()) > MAX_PASSWORD_CODE_POINTS) {
            metrics.recordEmployeeLogin(false);
            throw new BadCredentialsException("Неверные учётные данные");
        }
        var employee = employees.findByUsername(username).orElse(null);
        String hash = employee == null ? DUMMY_HASH : employee.getPasswordHash();
        boolean matches = passwords.matches(password, hash);
        if (employee == null || !employee.isActive() || !matches) {
            metrics.recordEmployeeLogin(false);
            throw new BadCredentialsException("Неверные учётные данные");
        }
        var session = transactions.execute(status -> startSession(employee.getId(), hash, previousToken));
        metrics.recordEmployeeLogin(true);
        return session;
    }

    private RefreshSessionService.Tokens startSession(long employeeId, String verifiedHash, String previousToken) {
        // Argon2id выполняется до транзакции. Под блокировкой проверяем, что данные ещё актуальны.
        var current = employees.findByIdForShare(employeeId).orElse(null);
        if (current == null || !current.isActive() || !verifiedHash.equals(current.getPasswordHash())) {
            metrics.recordEmployeeLogin(false);
            throw new BadCredentialsException("Неверные учётные данные");
        }
        return sessions.start(EMPLOYEE, employeeId, previousToken, issueAccessToken(current));
    }

    @Transactional
    public Optional<RefreshSessionService.Tokens> refresh(String token) {
        // Как при изменении сотрудника: сначала блокируем сотрудника, затем его сессию.
        return sessions.findEmployeeId(token)
                .flatMap(employees::findByIdForShare)
                .flatMap(employee -> sessions.rotate(
                        EMPLOYEE,
                        token,
                        id -> employee.getId() == id && employee.isActive()
                                ? Optional.of(issueAccessToken(employee))
                                : Optional.empty()));
    }

    private String issueAccessToken(EmployeeEntity employee) {
        return tokens.issue(
                employee.getUsername(),
                Map.of(
                        "employee_id", employee.getId(),
                        "role", employee.getRole().name(),
                        "place_id", employee.getPlaceId(),
                        "full_name", employee.getFullName()));
    }
}
