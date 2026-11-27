package shawarma.customer.auth.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.metrics.BusinessMetrics;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.customer.auth.persistence.CustomerRepository;

@Service
@RequiredArgsConstructor
public class CustomerAuthService {

    private final CustomerRepository customers;
    private final CustomerPasswords passwords;
    private final JwtTokenIssuer tokens;
    private final Clock clock;
    private final BusinessMetrics metrics;

    @Transactional
    public RegisteredCustomer register(
            String name,
            String phone,
            String password) {

        String passwordHash = passwords.encodeForRegistration(password);
        Instant now = clock.instant();

        long userId = customers.insert(phone, passwordHash, name, now)
                .orElseThrow(() -> new ApiException(
                        ErrorCode.PHONE_ALREADY_REGISTERED,
                        "Этот номер телефона уже зарегистрирован"));

        metrics.recordCustomerRegistered();
        return new RegisteredCustomer(userId, name, phone, now);
    }

    @Transactional(readOnly = true)
    public String login(String phone, String password) {
        passwords.validateForLogin(password);

        var customer = customers.findByPhone(phone).orElse(null);

        String passwordHash =
                customer == null ? null : customer.passwordHash();

        boolean matches = passwords.matches(password, passwordHash);

        if (customer == null || !matches) {
            metrics.recordCustomerLogin(false);
            throw new BadCredentialsException("Неверные учётные данные");
        }

        String token = tokens.issue(customer.phone(), Map.of(
                "user_id", customer.id(),
                "name", customer.name(),
                "role", "ROLE_CUSTOMER"));
        metrics.recordCustomerLogin(true);
        return token;
    }
}