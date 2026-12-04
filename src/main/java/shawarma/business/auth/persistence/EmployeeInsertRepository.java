package shawarma.business.auth.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import shawarma.business.auth.domain.EmployeeRole;

@Repository
@RequiredArgsConstructor
public class EmployeeInsertRepository {

    private final JdbcClient jdbc;

    public Optional<Long> insert(
            long placeId, String username, String passwordHash, String fullName, EmployeeRole role, Instant createdAt) {
        return jdbc.sql("""
				INSERT INTO employees (place_id, username, password_hash, full_name, role, is_active, created_at)
				VALUES (:placeId, :username, :passwordHash, :fullName, :role, true, :createdAt)
				ON CONFLICT ON CONSTRAINT uq_employees_username DO NOTHING
				RETURNING id
				""")
                .param("placeId", placeId)
                .param("username", username)
                .param("passwordHash", passwordHash)
                .param("fullName", fullName)
                .param("role", role.name())
                .param("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                .query(Long.class)
                .optional();
    }
}
