package shawarma.customer.auth.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class CustomerRepository {

    private static final String ACCOUNT_BY_ID = """
            SELECT id, phone, password_hash, name
            FROM users
            WHERE id = :userId
            """;
    private static final String USER_ID = "userId";
    private static final RowMapper<CustomerAccount> ACCOUNT = (result, rowNumber) -> new CustomerAccount(
            result.getLong("id"),
            result.getString("phone"),
            result.getString("password_hash"),
            result.getString("name"));

    private final JdbcClient jdbc;

    public Optional<CustomerAccount> findByPhone(String phone) {
        return jdbc.sql("""
                SELECT id, phone, password_hash, name
                FROM users
                WHERE phone = :phone
                """).param("phone", phone).query(ACCOUNT).optional();
    }

    public Optional<CustomerAccount> findById(long userId) {
        return jdbc.sql(ACCOUNT_BY_ID).param(USER_ID, userId).query(ACCOUNT).optional();
    }

    public Optional<CustomerAccount> findByIdForShare(long userId) {
        return jdbc.sql(ACCOUNT_BY_ID + "FOR SHARE")
                .param(USER_ID, userId)
                .query(ACCOUNT)
                .optional();
    }

    public Optional<Long> insert(String phone, String passwordHash, String name, Instant createdAt) {

        return jdbc.sql("""
                INSERT INTO users (
                    phone,
                    password_hash,
                    name,
                    created_at
                )
                VALUES (
                    :phone,
                    :passwordHash,
                    :name,
                    :createdAt
                )
                ON CONFLICT ON CONSTRAINT uq_users_phone DO NOTHING
                RETURNING id
                """)
                .param("phone", phone)
                .param("passwordHash", passwordHash)
                .param("name", name)
                .param("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                .query(Long.class)
                .optional();
    }

    public boolean lockById(long userId) {
        return jdbc.sql("""
            SELECT id
            FROM users
            WHERE id = :userId
            FOR UPDATE
            """).param(USER_ID, userId).query(Long.class).optional().isPresent();
    }
}
