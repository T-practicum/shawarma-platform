package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static shawarma.support.PlaceScheduleExamples.at;

import jakarta.persistence.EntityManager;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.security.EmployeePrincipal;
import shawarma.business.place.application.PlaceService;
import shawarma.business.place.application.PlaceService.ScheduleUpdate;
import shawarma.business.place.application.PlaceTransactions;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.shared.place.PlaceStatus;
import shawarma.support.MutableClock;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({PostgresTestConfiguration.class, PlaceScheduleOperationsIntegrationTest.TimeConfig.class})
class PlaceScheduleOperationsIntegrationTest {

    private static final String OPEN_STATUS = "OPEN";

    private static final String STATUS_OPERATION = "status";
    private static final String SCHEDULE_OPERATION = "schedule";
    private static final String COORDINATES_URL = "/api/v1/business/places/{id}/coordinates";
    private static final String MANAGER_ROLE = "MANAGER";
    private static final String FIRST_COORDINATES = """
            {"coordinates":{"latitude":54.735147,"longitude":55.958727},"expected_coordinates":null}
            """;
    private static final String OTHER_COORDINATES = """
            {"coordinates":{"latitude":-90,"longitude":180},"expected_coordinates":null}
            """;

    private static final Instant NOW = at("12:00:00");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JwtTokenIssuer tokens;

    @Autowired
    private MutableClock clock;

    @Autowired
    private PlaceService service;

    @Autowired
    private PlaceTransactions transactions;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private EntityManager entityManager;

    private long own;
    private long foreign;
    private long managerId;

    @BeforeEach
    void resetPlaces() {
        clock.set(NOW);
        own = requireNonNull(
                jdbc.queryForObject("SELECT place_id FROM employees WHERE username = 'dev_vuz_manager'", Long.class));
        foreign = requireNonNull(
                jdbc.queryForObject("SELECT place_id FROM employees WHERE username = 'dev_hub_manager'", Long.class));
        managerId = requireNonNull(
                jdbc.queryForObject("SELECT id FROM employees WHERE username = 'dev_vuz_manager'", Long.class));
        jdbc.update("UPDATE places SET status = 'OPEN', paused_until = NULL, pause_started_at = NULL, "
                + "opening_time = '10:00', closing_time = '22:00', latitude = NULL, longitude = NULL");
    }

    @Test
    void managedStatusRefreshesExpiredPauseAndReturnsOnlyContractFields() throws Exception {
        setPause(NOW.minusSeconds(60), NOW);
        String orders = snapshot("orders");
        String items = snapshot("order_items");
        var response = mvc.perform(manager(STATUS_OPERATION, own))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.place_id").value(own))
                .andExpect(jsonPath("$.name")
                        .value(jdbc.queryForObject("SELECT name FROM places WHERE id = ?", String.class, own)))
                .andExpect(jsonPath("$.status").value(OPEN_STATUS))
                .andExpect(jsonPath("$.opening_time").value("10:00"))
                .andExpect(jsonPath("$.closing_time").value("22:00"))
                .andReturn()
                .getResponse();
        var body = json.readTree(response.getContentAsString());
        assertThat(body.size()).isEqualTo(8);
        assertThat(body.get("coordinates").isNull()).isTrue();
        assertThat(body.get("photo").isNull()).isTrue();
        assertThat(body.has("paused_until")).isTrue();
        assertThat(body.get("paused_until").isNull()).isTrue();
        assertPauseCleared(OPEN_STATUS);
        assertThat(snapshot("orders")).isEqualTo(orders);
        assertThat(snapshot("order_items")).isEqualTo(items);
    }

    @Test
    void partialUpdatesKeepOmittedHoursAndApplyNewStatusImmediately() throws Exception {
        String orders = snapshot("orders");
        String items = snapshot("order_items");
        mvc.perform(manager(SCHEDULE_OPERATION, own).content("{\"opening_time\":\"13:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.opening_time").value("13:00"))
                .andExpect(jsonPath("$.closing_time").value("22:00"))
                .andExpect(jsonPath("$.status").value("CLOSED"));
        mvc.perform(manager(SCHEDULE_OPERATION, own).content("{\"opening_time\":\"11:00\",\"closing_time\":\"12:10\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSING_SOON"));
        mvc.perform(manager(SCHEDULE_OPERATION, own).content("{\"closing_time\":\"23:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.opening_time").value("11:00"))
                .andExpect(jsonPath("$.closing_time").value("23:00"))
                .andExpect(jsonPath("$.status").value(OPEN_STATUS));
        assertThat(jdbc.queryForObject("SELECT opening_time::text FROM places WHERE id = ?", String.class, foreign))
                .isEqualTo("10:00:00");
        assertThat(jdbc.queryForObject("SELECT closing_time::text FROM places WHERE id = ?", String.class, foreign))
                .isEqualTo("22:00:00");
        assertThat(snapshot("orders")).isEqualTo(orders);
        assertThat(snapshot("order_items")).isEqualTo(items);
    }

    @ParameterizedTest
    @ValueSource(strings = {"12:15", "23:00"})
    void pauseSurvivesWhenNewScheduleStillAcceptsOrders(String closing) throws Exception {
        setPause(NOW.minusSeconds(60), NOW.plusSeconds(3600));
        var response = mvc.perform(manager(SCHEDULE_OPERATION, own).content("{\"closing_time\":\"" + closing + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(PlaceStatus.PAUSED.name()))
                .andReturn()
                .getResponse();
        assertThat(Instant.parse(json.readTree(response.getContentAsString())
                        .get("paused_until")
                        .asString()))
                .isEqualTo(NOW.plusSeconds(3600));
        assertThat(jdbc.queryForObject("SELECT pause_started_at FROM places WHERE id = ?", Timestamp.class, own)
                        .toInstant())
                .isEqualTo(NOW.minusSeconds(60));
    }

    @ParameterizedTest
    @CsvSource({"12:14,CLOSING_SOON", "11:59,CLOSED"})
    void pauseClearsWhenNewScheduleStopsAcceptingOrders(String closing, String expected) throws Exception {
        setPause(NOW.minusSeconds(60), NOW.plusSeconds(3600));
        mvc.perform(manager(SCHEDULE_OPERATION, own).content("{\"closing_time\":\"" + closing + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(expected));
        assertPauseCleared(expected);
    }

    @Test
    void extendingHoursDoesNotRestorePauseEndedByOldScheduleOrPreviousDay() throws Exception {
        setPause(NOW, null);
        clock.set(at("21:45:00.000001"));
        mvc.perform(manager(SCHEDULE_OPERATION, own).content("{\"closing_time\":\"23:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(OPEN_STATUS));
        assertPauseCleared(OPEN_STATUS);
        setPause(NOW, null);
        clock.set(NOW.plusSeconds(86400));
        mvc.perform(manager(SCHEDULE_OPERATION, own).content("{\"opening_time\":\"09:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(OPEN_STATUS));
        assertPauseCleared(OPEN_STATUS);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "{",
                "[]",
                "null",
                "true",
                "5",
                "\"text\"",
                "{}",
                "{\"opening_time\":null}",
                "{\"closing_time\":null}",
                "{\"opening_time\":\"\"}",
                "{\"opening_time\":\"9:00\"}",
                "{\"opening_time\":\"10:0\"}",
                "{\"opening_time\":\"24:00\"}",
                "{\"closing_time\":\"22:60\"}",
                "{\"opening_time\":\"10:00:00\"}",
                "{\"opening_time\":\" 10:00\"}",
                "{\"opening_time\":1000}",
                "{\"opening_time\":true}",
                "{\"opening_time\":[]}",
                "{\"opening_time\":{}}",
                "{\"openingTime\":\"10:00\"}",
                "{\"closing_time\":\"23:00\",\"extra\":null}",
                "{\"opening_time\":\"22:00\"}",
                "{\"closing_time\":\"10:00\"}",
                "{\"opening_time\":\"23:00\",\"closing_time\":\"10:00\"}"
            })
    void invalidScheduleLeavesDataUnchanged(String body) throws Exception {
        setPause(NOW.minusSeconds(60), NOW.plusSeconds(3600));
        String before = snapshot("places");
        mvc.perform(manager(SCHEDULE_OPERATION, own).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(snapshot("places")).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {STATUS_OPERATION, SCHEDULE_OPERATION})
    void onlyManagerOfOwnPlaceHasAccessAndIdentifiersAreValidated(String operation) throws Exception {
        mvc.perform(request(operation, own)).andExpect(status().isUnauthorized());
        mvc.perform(request(operation, own).header(HttpHeaders.AUTHORIZATION, "Bearer broken"))
                .andExpect(status().isUnauthorized());
        mvc.perform(request(operation, own).header(HttpHeaders.AUTHORIZATION, "Bearer " + token("COOK", own)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(request(operation, own)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                "Bearer "
                                        + tokens.issue(
                                                "customer",
                                                Map.of("role", "ROLE_CUSTOMER", "user_id", 1L, "name", "Клиент"))))
                .andExpect(status().isForbidden());
        mvc.perform(manager(operation, foreign)).andExpect(status().isForbidden());
        mvc.perform(manager(operation, Long.MAX_VALUE)).andExpect(status().isForbidden());
        mvc.perform(request(operation, Long.MAX_VALUE)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token("MANAGER", Long.MAX_VALUE)))
                .andExpect(status().isForbidden());
        for (String id : List.of("abc", "9223372036854775808")) {
            mvc.perform(manager(operation, id))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
    }

    @Test
    void serviceMethodsEnforceRoleAndPlace() {
        var update = new ScheduleUpdate(null, java.time.LocalTime.of(23, 0));
        try {
            SecurityContextHolder.clearContext();
            assertThatThrownBy(() -> service.status(own))
                    .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
            for (var employee : List.of(
                    new EmployeePrincipal(1L, EmployeeRole.COOK, own, "Повар"),
                    new EmployeePrincipal(1L, EmployeeRole.MANAGER, foreign, "Менеджер"))) {
                SecurityContextHolder.getContext()
                        .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                                employee, null, List.of(new SimpleGrantedAuthority("ROLE_" + employee.role()))));
                assertThatThrownBy(() -> service.status(own)).isInstanceOf(AccessDeniedException.class);
                assertThatThrownBy(() -> service.updateSchedule(own, update)).isInstanceOf(AccessDeniedException.class);
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void concurrentPartialUpdatesWaitForCheckoutAndKeepBothChanges() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2);
                var connection = dataSource.getConnection()) {
            lock(connection, "SHARE");
            var openingRequest = manager(SCHEDULE_OPERATION, own).content("{\"opening_time\":\"11:00\"}");
            var closingRequest = manager(SCHEDULE_OPERATION, own).content("{\"closing_time\":\"23:00\"}");
            var opening = executor.submit(
                    () -> mvc.perform(openingRequest).andReturn().getResponse().getStatus());
            var closing = executor.submit(
                    () -> mvc.perform(closingRequest).andReturn().getResponse().getStatus());
            awaitBlocked(2);
            connection.commit();
            assertThat(opening.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(closing.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            mvc.perform(manager(STATUS_OPERATION, own))
                    .andExpect(jsonPath("$.opening_time").value("11:00"))
                    .andExpect(jsonPath("$.closing_time").value("23:00"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {STATUS_OPERATION, SCHEDULE_OPERATION})
    void placeChangesRollBackWithOuterTransaction(String operation) {
        setPause(NOW.minusSeconds(60), NOW);
        String before = snapshot("places");
        try {
            SecurityContextHolder.getContext()
                    .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            new EmployeePrincipal(managerId, EmployeeRole.MANAGER, own, "Менеджер"),
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_MANAGER"))));
            new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
                var view = STATUS_OPERATION.equals(operation)
                        ? transactions.status(own)
                        : transactions.updateSchedule(own, new ScheduleUpdate(null, java.time.LocalTime.of(23, 0)));
                entityManager.flush();
                assertThat(view.status().name()).isEqualTo(OPEN_STATUS);
                assertPauseCleared(OPEN_STATUS);
                var expectedClosingTime = java.time.LocalTime.of(SCHEDULE_OPERATION.equals(operation) ? 23 : 22, 0);
                assertThat(jdbc.queryForObject("SELECT closing_time FROM places WHERE id = ?", java.sql.Time.class, own)
                                .toLocalTime())
                        .isEqualTo(expectedClosingTime);
                transaction.setRollbackOnly();
            });
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(snapshot("places")).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {STATUS_OPERATION, SCHEDULE_OPERATION})
    void currentTimeIsReadAfterWaitingForPlaceLock(String operation) throws Exception {
        clock.set(NOW.minusSeconds(1));
        setPause(NOW.minusSeconds(60), NOW);
        try (var executor = Executors.newSingleThreadExecutor();
                var connection = dataSource.getConnection()) {
            lock(connection, "UPDATE");
            var request = manager(operation, own);
            var result = executor.submit(() -> mvc.perform(request).andReturn().getResponse());
            awaitBlocked(1);
            clock.set(NOW);
            connection.commit();
            var response = result.get(10, TimeUnit.SECONDS);
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(json.readTree(response.getContentAsString())
                            .get("status")
                            .asString())
                    .isEqualTo(OPEN_STATUS);
            assertPauseCleared(OPEN_STATUS);
        }
    }

    private void setPause(Instant started, Instant until) {
        jdbc.update(
                "UPDATE places SET status = 'PAUSED', pause_started_at = ?, paused_until = ? WHERE id = ?",
                Timestamp.from(started),
                until == null ? null : Timestamp.from(until),
                own);
    }

    private void assertPauseCleared(String expected) {
        assertThat(jdbc.queryForObject("SELECT status FROM places WHERE id = ?", String.class, own))
                .isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT paused_until FROM places WHERE id = ?", Timestamp.class, own))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT pause_started_at FROM places WHERE id = ?", Timestamp.class, own))
                .isNull();
    }

    private String snapshot(String table) {
        return jdbc.queryForObject(
                "SELECT jsonb_agg(to_jsonb(t) ORDER BY id)::text FROM " + table + " t", String.class);
    }

    @Test
    void savesCoordinatesReadsThemBackAndResolvesStaleAndRepeatedUpdates() throws Exception {
        mvc.perform(patchCoordinates(own, MANAGER_ROLE, FIRST_COORDINATES))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coordinates.latitude").value(54.735147));
        mvc.perform(patchCoordinates(own, MANAGER_ROLE, FIRST_COORDINATES)).andExpect(status().isOk());
        mvc.perform(patchCoordinates(own, MANAGER_ROLE, OTHER_COORDINATES))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_COORDINATES_CONFLICT"));
        mvc.perform(patchCoordinates(own, MANAGER_ROLE, """
                        {"coordinates":{"latitude":-90,"longitude":180},
                         "expected_coordinates":{"latitude":54.7351470,"longitude":55.958727}}
                        """)).andExpect(status().isOk());
        mvc.perform(manager(STATUS_OPERATION, own))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coordinates.latitude").value(-90))
                .andExpect(jsonPath("$.coordinates.longitude").value(180));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"expected_coordinates\":null}",
                "{\"coordinates\":{\"latitude\":0,\"longitude\":0}}",
                "{\"coordinates\":{\"latitude\":0},\"expected_coordinates\":null}",
                "{\"coordinates\":{\"latitude\":\"0\",\"longitude\":0},\"expected_coordinates\":null}",
                "{\"coordinates\":{\"latitude\":0.0000001,\"longitude\":0},\"expected_coordinates\":null}",
                "{\"coordinates\":{\"latitude\":90.000001,\"longitude\":0},\"expected_coordinates\":null}",
                "{\"coordinates\":{\"latitude\":0,\"longitude\":-180.000001},\"expected_coordinates\":null}",
                "{\"coordinates\":{\"latitude\":0,\"longitude\":0},\"expected_coordinates\":{\"longitude\":0}}"
            })
    void invalidCoordinatesAreRejected(String body) throws Exception {
        mvc.perform(patchCoordinates(own, MANAGER_ROLE, body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void editingCoordinatesRequiresAManagerOfThePlace() throws Exception {
        mvc.perform(patch(COORDINATES_URL, own)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(FIRST_COORDINATES))
                .andExpect(status().isUnauthorized());
        mvc.perform(patchCoordinates(own, "COOK", FIRST_COORDINATES)).andExpect(status().isForbidden());
        mvc.perform(patchCoordinates(foreign, MANAGER_ROLE, FIRST_COORDINATES)).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void managerOperationsCheckCurrentEmployeeRecord(boolean active) throws Exception {
        jdbc.update("UPDATE employees SET is_active = ?, role = 'COOK' WHERE id = ?", active, managerId);
        try {
            int expected = active ? 403 : 401;
            String bearer = "Bearer " + token(MANAGER_ROLE, own);
            for (var request : List.of(
                    manager(STATUS_OPERATION, own),
                    manager(SCHEDULE_OPERATION, own),
                    patchCoordinates(own, MANAGER_ROLE, FIRST_COORDINATES),
                    post("/api/v1/business/places/{id}/pause", own)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}")
                            .header(HttpHeaders.AUTHORIZATION, bearer),
                    post("/api/v1/business/places/{id}/resume", own).header(HttpHeaders.AUTHORIZATION, bearer))) {
                mvc.perform(request).andExpect(status().is(expected));
            }
        } finally {
            jdbc.update("UPDATE employees SET is_active = true, role = 'MANAGER' WHERE id = ?", managerId);
        }
    }

    @Test
    void coordinatesCanBeClearedAndRetriedWithoutOverwritingAnUnexpectedPair() throws Exception {
        mvc.perform(patchCoordinates(own, MANAGER_ROLE, FIRST_COORDINATES)).andExpect(status().isOk());
        mvc.perform(patchCoordinates(own, MANAGER_ROLE, """
                        {"coordinates":null,"expected_coordinates":null}
                        """)).andExpect(status().isConflict());
        String clear = """
                {"coordinates":null,"expected_coordinates":{"latitude":54.735147,"longitude":55.958727}}
                """;
        mvc.perform(patchCoordinates(own, MANAGER_ROLE, clear))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coordinates").value(nullValue()));
        mvc.perform(patchCoordinates(own, MANAGER_ROLE, clear)).andExpect(status().isOk());
        mvc.perform(manager(STATUS_OPERATION, own))
                .andExpect(jsonPath("$.coordinates").value(nullValue()));
    }

    @Test
    void onlyOneOfTwoCoordinateUpdatesWithTheSameBaselineCommits() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2);
                var connection = dataSource.getConnection()) {
            lock(connection, "UPDATE");
            try {
                var first = executor.submit(() -> mvc.perform(patchCoordinates(own, MANAGER_ROLE, FIRST_COORDINATES))
                        .andReturn()
                        .getResponse()
                        .getStatus());
                var second = executor.submit(() -> mvc.perform(patchCoordinates(own, MANAGER_ROLE, OTHER_COORDINATES))
                        .andReturn()
                        .getResponse()
                        .getStatus());
                awaitBlocked(2);
                connection.commit();
                assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                        .containsExactlyInAnyOrder(200, 409);
            } finally {
                connection.rollback();
            }
        }
    }

    private MockHttpServletRequestBuilder patchCoordinates(long placeId, String role, String body) {
        String bearer = tokens.issue(
                "test-manager",
                Map.of("employee_id", managerId, "role", role, "place_id", own, "full_name", "Сотрудник"));
        return patch(COORDINATES_URL, placeId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private MockHttpServletRequestBuilder manager(String operation, Object placeId) {
        return request(operation, placeId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token("MANAGER", own));
    }

    private MockHttpServletRequestBuilder request(String operation, Object placeId) {
        String url = "/api/v1/business/places/{id}/" + operation;
        return STATUS_OPERATION.equals(operation)
                ? get(url, placeId)
                : patch(url, placeId).contentType(MediaType.APPLICATION_JSON).content("{\"closing_time\":\"23:00\"}");
    }

    private String token(String role, long placeId) {
        return tokens.issue(
                "test-employee",
                Map.of("employee_id", managerId, "role", role, "place_id", placeId, "full_name", "Сотрудник"));
    }

    private void lock(Connection connection, String mode) throws Exception {
        connection.setAutoCommit(false);
        try (var statement = connection.prepareStatement("SELECT id FROM places WHERE id = ? FOR " + mode)) {
            statement.setLong(1, own);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new AssertionError("Точка для блокировки не найдена, id=" + own);
                }
            }
        }
    }

    private void awaitBlocked(int count) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            int blocked = requireNonNull(jdbc.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity "
                            + "WHERE datname = current_database() AND wait_event_type = 'Lock' AND query LIKE '%places%'",
                    Integer.class));
            if (blocked >= count) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("Операции не дождались блокировки точки");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TimeConfig {
        @Bean
        MutableClock mutableClock() {
            return new MutableClock(NOW);
        }

        @Bean
        @Primary
        Clock testClock(MutableClock mutableClock) {
            return Clock.tick(mutableClock, Duration.ofNanos(1_000));
        }
    }
}
