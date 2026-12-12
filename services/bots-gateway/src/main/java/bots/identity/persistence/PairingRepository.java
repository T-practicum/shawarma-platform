package bots.identity.persistence;

import bots.channels.Channel;
import bots.identity.PairingStatus;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PairingRepository {
    private final JdbcClient db;

    public PairingRepository(JdbcClient db) {
        this.db = db;
    }

    public record Pending(String subject, boolean expired) {}

    public UUID create(String digest, long user, Channel.Provider provider) {
        return db.sql("INSERT INTO pairings(digest,user_id,provider) VALUES (?,?,?) RETURNING id")
                .params(digest, user, provider.name())
                .query(UUID.class)
                .single();
    }

    public Optional<Channel.Provider> findProvider(String digest) {
        return db.sql("SELECT provider FROM pairings WHERE digest=? AND expires_at>now()")
                .param(digest)
                .query(String.class)
                .optional()
                .map(Channel.Provider::valueOf);
    }

    public Optional<String> claim(String digest, String subject, String comparison) {
        return db.sql("""
                UPDATE pairings SET state='CLAIMED',subject=?,comparison_code=coalesce(comparison_code,?)
                WHERE digest=? AND expires_at>now() AND (state='PENDING' OR (state='CLAIMED' AND subject=?))
                RETURNING comparison_code
                """)
                .params(subject, comparison, digest, subject)
                .query(String.class)
                .optional();
    }

    public Optional<PairingStatus> findStatus(UUID id, long user) {
        return db.sql("""
                SELECT CASE WHEN expires_at<=now() AND state IN ('PENDING','CLAIMED') THEN 'EXPIRED'
                            WHEN state='CONFIRMING' THEN 'CLAIMED' ELSE state END,
                       provider,expires_at,comparison_code FROM pairings WHERE id=? AND user_id=?
                """)
                .params(id, user)
                .query((row, index) -> new PairingStatus(
                        PairingStatus.State.valueOf(row.getString(1)),
                        Channel.Provider.valueOf(row.getString(2)),
                        row.getObject(3, OffsetDateTime.class),
                        row.getString(4)))
                .optional();
    }

    public Optional<Pending> beginConfirmation(UUID id, long user, String comparison, UUID lease) {
        return db.sql("""
                UPDATE pairings SET state='CONFIRMING',lease_id=?,lease_until=now()+interval '60 seconds'
                WHERE id=? AND user_id=? AND comparison_code=?
                AND ((state='CLAIMED' AND expires_at>now())
                    OR (state='CONFIRMING' AND (lease_until IS NULL OR lease_until<=now())))
                RETURNING subject,expires_at<=now()
                """)
                .params(lease, id, user, comparison)
                .query((row, index) -> new Pending(row.getString(1), row.getBoolean(2)))
                .optional();
    }

    public boolean finish(UUID id, UUID lease, String state) {
        return db.sql("UPDATE pairings SET state=?,lease_id=NULL,lease_until=NULL WHERE id=? AND lease_id=?")
                        .params(state, id, lease)
                        .update()
                == 1;
    }
}
