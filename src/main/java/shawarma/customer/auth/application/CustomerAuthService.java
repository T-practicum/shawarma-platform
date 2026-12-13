package shawarma.customer.auth.application;

import static shawarma.common.security.session.RefreshScope.CUSTOMER;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.metrics.BusinessMetrics;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.common.security.session.RefreshSessionService;
import shawarma.customer.auth.persistence.CustomerAccount;
import shawarma.customer.auth.persistence.CustomerRepository;

@Service
@RequiredArgsConstructor
public class CustomerAuthService {

    private final CustomerRepository customers;
    private final CustomerPasswords passwords;
    private final JwtTokenIssuer tokens;
    private final RefreshSessionService sessions;
    private final Clock clock;
    private final BusinessMetrics metrics;
    private final TransactionTemplate transactions;

    @Transactional
    public RegisteredCustomer register(String name, String phone, String password) {

        String passwordHash = passwords.encodeForRegistration(password);
        Instant now = clock.instant();

        long userId = customers
                .insert(phone, passwordHash, name, now)
                .orElseThrow(() -> new ApiException(
                        ErrorCode.PHONE_ALREADY_REGISTERED, "Этот номер телефона уже зарегистрирован"));

        metrics.recordCustomerRegistered();
        return new RegisteredCustomer(userId, name, phone, now);
    }

    public RefreshSessionService.Tokens login(String phone, String password, String previousToken) {
        passwords.validateForLogin(password);

        var customer = customers.findByPhone(phone).orElse(null);

        String passwordHash = customer == null ? null : customer.passwordHash();

        boolean matches = passwords.matches(password, passwordHash);

        if (customer == null || !matches) {
            metrics.recordCustomerLogin(false);
            throw new BadCredentialsException("Неверные учётные данные");
        }

        var session = transactions.execute(status -> startSession(customer.id(), passwordHash, previousToken));
        metrics.recordCustomerLogin(true);
        return session;
    }

    private RefreshSessionService.Tokens startSession(long customerId, String verifiedHash, String previousToken) {
        var current = customers.findByIdForShare(customerId).orElse(null);
        if (current == null || !verifiedHash.equals(current.passwordHash())) {
            metrics.recordCustomerLogin(false);
            throw new BadCredentialsException("Неверные учётные данные");
        }
        return sessions.start(CUSTOMER, customerId, previousToken, issueAccessToken(current));
    }

    public Optional<RefreshSessionService.Tokens> refresh(String token) {
        return sessions.rotate(CUSTOMER, token, id -> customers.findById(id).map(this::issueAccessToken));
    }

    private String issueAccessToken(CustomerAccount customer) {
        return tokens.issue(
                customer.phone(),
                Map.of(
                        "user_id", customer.id(),
                        "name", customer.name(),
                        "role", "ROLE_CUSTOMER"));
    }
}
