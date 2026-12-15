package bots.identity.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class TicketRepository {
    private final JdbcClient db;

    public TicketRepository(JdbcClient db) {
        this.db = db;
    }

    public enum Operation {
        REGISTER,
        LINK
    }

    public record Claim(String subject, String name, boolean retry) {}

    public void issue(String digest, String subject, String name) {
        db.sql("INSERT INTO tickets(digest,subject,display_name) VALUES (?,?,?)")
                .params(digest, subject, name)
                .update();
    }

    public Optional<Claim> claim(String digest, Operation operation, Long actor, UUID lease) {
        return db.sql("""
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
                .query((row, index) -> new Claim(row.getString(1), row.getString(2), row.getBoolean(3)))
                .optional();
    }

    public boolean finish(String digest, UUID lease, boolean used) {
        return db.sql("UPDATE tickets SET used=?,lease_id=NULL,lease_until=NULL WHERE digest=? AND lease_id=?")
                        .params(used, digest, lease)
                        .update()
                == 1;
    }

    public Optional<Boolean> usedIfValid(String digest) {
        return db.sql("SELECT used FROM tickets WHERE digest=? AND (used OR expires_at>now())")
                .param(digest)
                .query(Boolean.class)
                .optional();
    }
}
