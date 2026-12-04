package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import shawarma.support.PostgresTestConfiguration;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import(PostgresTestConfiguration.class)
@Transactional
class PlaceQueryIntegrationTest {
    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager entityManager;

    @Test
    void listAndDetailsArePublicAndIncludeClosedPlaces() throws Exception {
        long id = requireNonNull(
                jdbc.queryForObject("""
				INSERT INTO places (name, address, status, opening_time, closing_time, created_at)
				VALUES ('Закрытая точка', 'Адрес', 'CLOSED', '10:00', '22:00', ?) RETURNING id
				""", Long.class, java.sql.Timestamp.from(Instant.parse("2026-11-08T07:00:00Z"))));
        mvc.perform(get("/api/v1/business/places"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + id + ")].name").value("Закрытая точка"));
        mvc.perform(get("/api/v1/business/places/{id}", id))
                .andExpect(status().isOk())
                .andExpect(content().json("""
						{"id":%d,"name":"Закрытая точка","address":"Адрес","status":"CLOSED",
						 "paused_until":null,"opening_time":"10:00","closing_time":"22:00","photo":null,"coordinates":null}
						""".formatted(id), JsonCompareMode.STRICT));

        jdbc.update("UPDATE places SET latitude = 54.735147, longitude = 55.958727 WHERE id = ?", id);
        entityManager.clear();
        mvc.perform(get("/api/v1/business/places"))
                .andExpect(jsonPath("$[?(@.id == " + id + ")].coordinates.latitude")
                        .value(contains(54.735147)));
        mvc.perform(get("/api/v1/business/places/{id}", id))
                .andExpect(jsonPath("$.coordinates.longitude").value(55.958727));
    }

    @Test
    void unknownPlaceReturnsNotFoundWithoutAuthentication() throws Exception {
        mvc.perform(get("/api/v1/business/places/{id}", Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }
}
