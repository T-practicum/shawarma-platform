package shawarma.common.security.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongFunction;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class RefreshSessionService {

    private static final Duration IDLE_LIFETIME = Duration.ofDays(7);
    private static final Duration ABSOLUTE_LIFETIME = Duration.ofDays(30);
    private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final RefreshSessionRepository sessions;
    private final Clock clock;

    public record Tokens(String accessToken, String refreshToken, Duration refreshMaxAge) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public Tokens start(RefreshScope scope, long accountId, String previousToken, String accessToken) {
        lock(scope, previousToken).ifPresent(session -> sessions.revoke(session.id(), clock.instant()));
        Instant now = clock.instant();
        String token = generateToken();
        sessions.insert(
                UUID.randomUUID(), scope, accountId, hash(token), now.plus(IDLE_LIFETIME), now.plus(ABSOLUTE_LIFETIME));
        return new Tokens(accessToken, token, IDLE_LIFETIME);
    }

    public Optional<Long> findEmployeeId(String token) {
        return isValidFormat(token) ? sessions.findEmployeeIdByToken(hash(token)) : Optional.empty();
    }

    @Transactional
    public Optional<Tokens> rotate(RefreshScope scope, String token, LongFunction<Optional<String>> issueAccessToken) {
        if (!isValidFormat(token)) {
            return Optional.empty();
        }
        String presentedHash = hash(token);
        var session = sessions.lockByToken(scope, presentedHash).orElse(null);
        Instant now = clock.instant();
        if (session == null || session.revoked() || !now.isBefore(session.expiresAt())) {
            return Optional.empty();
        }
        if (!session.currentTokenHash().equals(presentedHash)) {
            // Контроллер вернёт 401 после фиксации отзыва.
            sessions.revoke(session.id(), now);
            return Optional.empty();
        }
        var accessToken = issueAccessToken.apply(session.accountId());
        if (accessToken.isEmpty()) {
            sessions.revoke(session.id(), now);
            return Optional.empty();
        }
        Instant idleExpiresAt = now.plus(IDLE_LIFETIME);
        Instant absoluteExpiresAt = session.absoluteExpiresAt();
        Instant expiresAt = idleExpiresAt.isBefore(absoluteExpiresAt) ? idleExpiresAt : absoluteExpiresAt;
        String replacement = generateToken();
        sessions.rotate(session.id(), hash(replacement), expiresAt);
        return Optional.of(new Tokens(accessToken.orElseThrow(), replacement, Duration.between(now, expiresAt)));
    }

    @Transactional
    public void revoke(RefreshScope scope, String token) {
        lock(scope, token).ifPresent(session -> sessions.revoke(session.id(), clock.instant()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeEmployee(long employeeId) {
        sessions.revokeEmployee(employeeId, clock.instant());
    }

    private Optional<RefreshSessionRepository.Session> lock(RefreshScope scope, String token) {
        return isValidFormat(token) ? sessions.lockByToken(scope, hash(token)) : Optional.empty();
    }

    private static boolean isValidFormat(String token) {
        return token != null && TOKEN_FORMAT.matcher(token).matches();
    }

    private static String generateToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hash(String token) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 недоступен", exception);
        }
    }
}
