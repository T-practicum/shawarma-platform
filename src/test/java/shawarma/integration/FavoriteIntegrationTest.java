package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.support.PostgresTestConfiguration;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import(PostgresTestConfiguration.class)
@Transactional
class FavoriteIntegrationTest {

    private static final String FAVORITES = "/api/v1/favorites";
    private static final String FAVORITE = FAVORITES + "/{placeId}";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtTokenIssuer tokens;

    @Test
    void returnsCurrentPlaceCardsInSaveOrderWithoutDuplicates() throws Exception {
        String customer = customer("+79000005501");
        long first = place("Первая точка");
        long second = place("Вторая точка");

        mvc.perform(get(FAVORITES).header(HttpHeaders.AUTHORIZATION, customer))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        mvc.perform(put(FAVORITE, first).header(HttpHeaders.AUTHORIZATION, customer))
                .andExpect(status().isNoContent());
        jdbc.update("UPDATE favorites SET created_at = '2000-01-01T00:00:00Z' WHERE place_id = ?", first);
        mvc.perform(put(FAVORITE, second).header(HttpHeaders.AUTHORIZATION, customer))
                .andExpect(status().isNoContent());
        mvc.perform(put(FAVORITE, first).header(HttpHeaders.AUTHORIZATION, customer))
                .andExpect(status().isNoContent());

        jdbc.update(
                "UPDATE places SET status = 'OPEN', latitude = 54.735147, longitude = 55.958727 WHERE id = ?", second);
        mvc.perform(get(FAVORITES).header(HttpHeaders.AUTHORIZATION, customer))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        [
                          {"id":%d,"name":"Вторая точка","address":"Адрес","status":"OPEN",
                           "paused_until":null,"opening_time":"10:00","closing_time":"22:00","photo":null,
                           "coordinates":{"latitude":54.735147,"longitude":55.958727}},
                          {"id":%d,"name":"Первая точка","address":"Адрес","status":"CLOSED",
                           "paused_until":null,"opening_time":"10:00","closing_time":"22:00","photo":null,"coordinates":null}
                        ]
                        """.formatted(second, first), JsonCompareMode.STRICT));
    }

    @Test
    void removesOnlyTheCurrentCustomersFavoriteAndAllowsRetries() throws Exception {
        String owner = customer("+79000005502");
        String other = customer("+79000005503");
        long placeId = place("Точка");

        mvc.perform(put(FAVORITE, placeId).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isNoContent());
        mvc.perform(get(FAVORITES).header(HttpHeaders.AUTHORIZATION, other))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
        mvc.perform(put(FAVORITE, placeId).header(HttpHeaders.AUTHORIZATION, other))
                .andExpect(status().isNoContent());
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(delete(FAVORITE, placeId).header(HttpHeaders.AUTHORIZATION, other))
                    .andExpect(status().isNoContent());
        }
        mvc.perform(get(FAVORITES).header(HttpHeaders.AUTHORIZATION, other))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
        mvc.perform(get(FAVORITES).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(placeId));
    }

    @Test
    void requiresCustomerAuthenticationForAllOperations() throws Exception {
        String employee = "Bearer "
                + tokens.issue(
                        "employee", Map.of("employee_id", 1L, "role", "COOK", "place_id", 1L, "full_name", "Повар"));

        for (var request : new org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder[] {
            get(FAVORITES), put(FAVORITE, 1L), delete(FAVORITE, 1L)
        }) {
            mvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("AUTHENTICATION_FAILED"));
            mvc.perform(request.header(HttpHeaders.AUTHORIZATION, employee))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
    }

    @Test
    void unknownPlaceCannotBeSaved() throws Exception {
        String customer = customer("+79000005504");
        mvc.perform(put(FAVORITE, "invalid").header(HttpHeaders.AUTHORIZATION, customer))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(delete(FAVORITE, Long.MAX_VALUE).header(HttpHeaders.AUTHORIZATION, customer))
                .andExpect(status().isNoContent());
        mvc.perform(put(FAVORITE, Long.MAX_VALUE).header(HttpHeaders.AUTHORIZATION, customer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void deletedCustomerCannotSaveFavorite() throws Exception {
        String phone = "+79000005505";
        String customer = customer(phone);
        long placeId = place("Точка");
        jdbc.update("DELETE FROM users WHERE phone = ?", phone);

        mvc.perform(put(FAVORITE, placeId).header(HttpHeaders.AUTHORIZATION, customer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    private String customer(String phone) {
        long id = requireNonNull(jdbc.queryForObject("""
                INSERT INTO users (phone, password_hash, name, created_at)
                VALUES (?, 'unused', 'Клиент', '2000-01-01T00:00:00Z') RETURNING id
                """, Long.class, phone));
        return "Bearer " + tokens.issue(phone, Map.of("user_id", id, "name", "Клиент", "role", "ROLE_CUSTOMER"));
    }

    private long place(String name) {
        return requireNonNull(jdbc.queryForObject("""
                INSERT INTO places (name, address, status, opening_time, closing_time, created_at)
                VALUES (?, 'Адрес', 'CLOSED', '10:00', '22:00', '2000-01-01T00:00:00Z') RETURNING id
                """, Long.class, name));
    }
}
