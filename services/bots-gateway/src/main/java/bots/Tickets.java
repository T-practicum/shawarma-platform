package bots;

import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class Tickets {
    enum Operation {
        REGISTER,
        LINK
    }

    record Identity(String subject, String name) {}

    record Claim(Identity identity, boolean retry) {}

    private final JdbcClient db;

    Tickets(JdbcClient db) {
        this.db = db;
    }

    void issue(String digest, Identity identity) {
        db.sql("INSERT INTO tickets(digest,subject,display_name) VALUES (?,?,?)")
                .params(digest, identity.subject(), identity.name())
                .update();
    }

    <T> T redeem(String digest, Operation operation, Long actor, Function<Claim, T> action) {
        UUID lease = UUID.randomUUID();
        var claim = db.sql("""
                UPDATE tickets SET operation=:operation,actor=:actor,lease_id=:lease,
                    lease_until=now()+interval '60 seconds',attempts=attempts+1
                WHERE digest=:digest AND NOT used AND expires_at>now()
                    AND (lease_until IS NULL OR lease_until<=now())
                    AND (operation IS NULL OR (operation=:operation AND actor IS NOT DISTINCT FROM :actor))
                RETURNING subject,display_name,attempts>1
                """)
                .param("digest", digest)
                .param("operation", operation.name())
                .param("actor", actor, java.sql.Types.BIGINT)
                .param("lease", lease)
                .query((row, index) -> new Claim(new Identity(row.getString(1), row.getString(2)), row.getBoolean(3)))
                .optional()
                .orElseThrow(() -> rejected(digest));
        try {
            T result = action.apply(claim);
            if (!finish(digest, lease, true)) throw Failure.unavailable();
            return result;
        } catch (RuntimeException failure) {
            try {
                boolean conflict = failure instanceof Failure error && error.status == 409;
                finish(digest, lease, conflict);
            } catch (RuntimeException releaseFailure) {
                failure.addSuppressed(releaseFailure);
            }
            throw failure;
        }
    }

    private boolean finish(String digest, UUID lease, boolean used) {
        return db.sql("UPDATE tickets SET used=?,lease_id=NULL,lease_until=NULL WHERE digest=? AND lease_id=?")
                        .params(used, digest, lease)
                        .update()
                == 1;
    }

    private Failure rejected(String digest) {
        return db.sql("""
                SELECT CASE WHEN used THEN 'MINIAPP_TICKET_USED'
                     ELSE 'MINIAPP_TICKET_IN_PROGRESS' END
                FROM tickets WHERE digest=? AND (used OR expires_at>now())
                """)
                .param(digest)
                .query(String.class)
                .optional()
                .map(code -> new Failure(409, code))
                .orElseGet(Failure::unauthorized);
    }
}
