package shawarma.common.security.session;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class RefreshSessionRepository {

    private static final String SESSION_ID = "sessionId";
    private static final String TOKEN_HASH = "tokenHash";
    private static final String EXPIRES_AT = "expiresAt";
    private static final String NOW = "now";

    private final JdbcClient jdbc;

    record Session(
            UUID id,
            long accountId,
            String currentTokenHash,
            Instant expiresAt,
            Instant absoluteExpiresAt,
            boolean revoked) {}

    void insert(
            UUID id, RefreshScope scope, long accountId, String hash, Instant expiresAt, Instant absoluteExpiresAt) {
        jdbc.sql("""
                INSERT INTO refresh_sessions (id, user_id, employee_id, current_token_hash, expires_at, absolute_expires_at)
                VALUES (:sessionId, :userId, :employeeId, :tokenHash, :expiresAt, :absoluteExpiresAt)
                """)
                .param(SESSION_ID, id)
                .param("userId", scope == RefreshScope.CUSTOMER ? accountId : null, Types.BIGINT)
                .param("employeeId", scope == RefreshScope.EMPLOYEE ? accountId : null, Types.BIGINT)
                .param(TOKEN_HASH, hash)
                .param(EXPIRES_AT, utc(expiresAt))
                .param("absoluteExpiresAt", utc(absoluteExpiresAt))
                .update();
        rememberToken(id, hash);
    }

    Optional<Long> findEmployeeIdByToken(String hash) {
        return jdbc.sql("""
                SELECT s.employee_id
                FROM refresh_session_tokens t
                JOIN refresh_sessions s ON s.id = t.session_id
                WHERE t.token_hash = :tokenHash AND s.employee_id IS NOT NULL AND s.revoked_at IS NULL
                """).param(TOKEN_HASH, hash).query(Long.class).optional();
    }

    Optional<Session> lockByToken(RefreshScope scope, String hash) {
        // Состояние текущего токена находится в блокируемой строке. PostgreSQL перечитывает её после ожидания.
        return jdbc.sql("""
                SELECT s.id, COALESCE(s.user_id, s.employee_id) AS account_id, s.current_token_hash,
                       s.expires_at, s.absolute_expires_at, s.revoked_at IS NOT NULL AS revoked
                FROM refresh_session_tokens t
                JOIN refresh_sessions s ON s.id = t.session_id
                WHERE t.token_hash = :tokenHash AND (s.employee_id IS NOT NULL) = :employee
                FOR UPDATE OF s
                """)
                .param(TOKEN_HASH, hash)
                .param("employee", scope == RefreshScope.EMPLOYEE)
                .query((row, index) -> new Session(
                        row.getObject("id", UUID.class),
                        row.getLong("account_id"),
                        row.getString("current_token_hash"),
                        row.getObject("expires_at", OffsetDateTime.class).toInstant(),
                        row.getObject("absolute_expires_at", OffsetDateTime.class)
                                .toInstant(),
                        row.getBoolean("revoked")))
                .optional();
    }

    void rotate(UUID id, String hash, Instant expiresAt) {
        jdbc.sql("""
                UPDATE refresh_sessions SET current_token_hash = :tokenHash, expires_at = :expiresAt
                WHERE id = :sessionId
                """)
                .param(SESSION_ID, id)
                .param(TOKEN_HASH, hash)
                .param(EXPIRES_AT, utc(expiresAt))
                .update();
        rememberToken(id, hash);
    }

    void revoke(UUID id, Instant now) {
        jdbc.sql("""
                UPDATE refresh_sessions SET revoked_at = :now, expires_at = LEAST(expires_at, :now)
                WHERE id = :sessionId AND revoked_at IS NULL
                """).param(SESSION_ID, id).param(NOW, utc(now)).update();
    }

    void revokeEmployee(long employeeId, Instant now) {
        jdbc.sql("""
                UPDATE refresh_sessions SET revoked_at = :now, expires_at = LEAST(expires_at, :now)
                WHERE employee_id = :employeeId AND revoked_at IS NULL
                """).param("employeeId", employeeId).param(NOW, utc(now)).update();
    }

    void deleteExpired(Instant now) {
        jdbc.sql("""
                DELETE FROM refresh_sessions
                WHERE id IN (
                    SELECT id FROM refresh_sessions WHERE expires_at <= :now
                    ORDER BY expires_at LIMIT 500 FOR UPDATE SKIP LOCKED
                )
                """).param(NOW, utc(now)).update();
    }

    private void rememberToken(UUID id, String hash) {
        jdbc.sql("INSERT INTO refresh_session_tokens (token_hash, session_id) VALUES (:tokenHash, :sessionId)")
                .param(SESSION_ID, id)
                .param(TOKEN_HASH, hash)
                .update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
