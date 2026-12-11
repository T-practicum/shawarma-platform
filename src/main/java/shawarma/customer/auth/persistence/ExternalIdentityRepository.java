package shawarma.customer.auth.persistence;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ExternalIdentityRepository {

    private final JdbcClient jdbc;

    public Optional<Long> findOwner(String issuer, String subject) {
        return jdbc.sql("""
                SELECT user_id FROM customer_external_identities
                WHERE issuer = :issuer AND subject = :subject
                """)
                .param("issuer", issuer)
                .param("subject", subject)
                .query(Long.class)
                .optional();
    }

    public boolean insert(String issuer, String subject, long userId) {
        return jdbc.sql("""
                INSERT INTO customer_external_identities (issuer, subject, user_id)
                VALUES (:issuer, :subject, :userId)
                ON CONFLICT (issuer, subject) DO NOTHING
                """)
                        .param("issuer", issuer)
                        .param("subject", subject)
                        .param("userId", userId)
                        .update()
                == 1;
    }
}
