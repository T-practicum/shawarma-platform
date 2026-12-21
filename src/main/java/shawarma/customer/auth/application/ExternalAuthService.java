package shawarma.customer.auth.application;

import static shawarma.common.security.session.RefreshScope.CUSTOMER;

import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.metrics.BusinessMetrics;
import shawarma.common.security.session.RefreshSessionService;
import shawarma.customer.auth.persistence.CustomerAccount;
import shawarma.customer.auth.persistence.CustomerRepository;
import shawarma.customer.auth.persistence.ExternalIdentityRepository;

@Service
@RequiredArgsConstructor
public class ExternalAuthService {

    private final CustomerRepository customers;
    private final ExternalIdentityRepository identities;
    private final RefreshSessionService sessions;
    private final CustomerAccessTokens tokens;
    private final Clock clock;
    private final BusinessMetrics metrics;

    @Transactional
    public RefreshSessionService.Tokens session(String issuer, String subject, String previousToken) {
        var customer = identities
                .findOwner(issuer, subject)
                .flatMap(customers::findByIdForShare)
                .orElseThrow(() -> new ApiException(
                        ErrorCode.EXTERNAL_IDENTITY_NOT_LINKED, "Внешняя учётная запись не привязана"));
        var session = sessions.start(CUSTOMER, customer.id(), previousToken, tokens.issue(customer));
        metrics.recordCustomerLoginAfterCommit();
        return session;
    }

    @Transactional
    public RefreshSessionService.Tokens register(String issuer, String subject, String name, String previousToken) {
        long userId = customers.insert(null, null, name, clock.instant()).orElseThrow();
        if (!identities.insert(issuer, subject, userId)) {
            throw identityConflict();
        }
        var customer = new CustomerAccount(userId, null, null, name);
        var session = sessions.start(CUSTOMER, userId, previousToken, tokens.issue(customer));
        metrics.recordCustomerRegistered();
        return session;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void link(String issuer, String subject, long userId) {
        customers
                .findByIdForShare(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Клиент не найден"));
        if (!identities.insert(issuer, subject, userId)
                && identities.findOwner(issuer, subject).orElse(-1L) != userId) {
            throw identityConflict();
        }
    }

    public long owner(String issuer, String subject) {
        return identities
                .findOwner(issuer, subject)
                .orElseThrow(() -> new ApiException(
                        ErrorCode.EXTERNAL_IDENTITY_NOT_LINKED, "Внешняя учётная запись не привязана"));
    }

    private static ApiException identityConflict() {
        return new ApiException(ErrorCode.EXTERNAL_IDENTITY_CONFLICT, "Внешняя учётная запись уже привязана");
    }
}
