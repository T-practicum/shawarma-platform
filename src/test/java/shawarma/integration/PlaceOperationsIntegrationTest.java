package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static shawarma.support.PlaceScheduleExamples.at;

import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.security.EmployeePrincipal;
import shawarma.business.place.application.PlaceService;
import shawarma.business.place.application.PlaceStatusUpdater;
import shawarma.business.place.domain.PlaceState;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.shared.place.PlaceStatus;
import shawarma.support.MutableClock;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({PostgresTestConfiguration.class, PlaceOperationsIntegrationTest.TimeConfig.class})
class PlaceOperationsIntegrationTest {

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
    private PlaceStatusUpdater updater;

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
                + "opening_time = '10:00', closing_time = '22:00'");
    }

    @Test
    void timedPauseHasExactResponseAndDoesNotChangeOtherPlacesOrOrders() throws Exception {
        String orders = snapshot("orders");
        String items = snapshot("order_items");
        clock.set(NOW.plusNanos(123456789));
        Instant started = NOW.plusNanos(123456000);
        var response = pause("{\"pause_minutes\":20}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.place_id").value(own))
                .andExpect(jsonPath("$.status").value("PAUSED"))
                .andReturn()
                .getResponse();
        var body = json.readTree(response.getContentAsString());
        assertThat(body.size()).isEqualTo(3);
        assertThat(Instant.parse(body.get("paused_until").asString())).isEqualTo(started.plusSeconds(1200));
        assertThat(state(own)).isEqualTo(new PlaceState(PlaceStatus.PAUSED, started.plusSeconds(1200), started));
        assertThat(state(foreign)).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
        assertThat(snapshot("orders")).isEqualTo(orders);
        assertThat(snapshot("order_items")).isEqualTo(items);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"pause_minutes\":null}"})
    void indefinitePauseIncludesExplicitNullAndRepeatDoesNotExtendIt(String requestBody) throws Exception {
        var response = pause(requestBody).andExpect(status().isOk()).andReturn().getResponse();
        var body = json.readTree(response.getContentAsString());
        assertThat(body.has("paused_until")).isTrue();
        assertThat(body.get("paused_until").isNull()).isTrue();
        clock.set(NOW.plusSeconds(60));
        pause("{\"pause_minutes\":40}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_PAUSE_NOT_ALLOWED"));
        assertThat(state(own)).isEqualTo(new PlaceState(PlaceStatus.PAUSED, null, NOW));
    }

    @Test
    void repeatTimedPauseIsRejectedButNewPauseAtExpiryIsAllowed() throws Exception {
        pause("{\"pause_minutes\":1}").andExpect(status().isOk());
        clock.set(NOW.plusSeconds(59));
        pause("{\"pause_minutes\":5}").andExpect(status().isConflict());
        assertThat(state(own)).isEqualTo(new PlaceState(PlaceStatus.PAUSED, NOW.plusSeconds(60), NOW));
        clock.set(NOW.plusSeconds(60));
        pause("{\"pause_minutes\":5}").andExpect(status().isOk());
        assertThat(state(own)).isEqualTo(new PlaceState(PlaceStatus.PAUSED, NOW.plusSeconds(360), NOW.plusSeconds(60)));
    }

    @Test
    void acceptsMaximumDurationWithoutOverflowOrClippingToClosing() throws Exception {
        pause("{\"pause_minutes\":2147483647}").andExpect(status().isOk());
        assertThat(state(own).pausedUntil()).isEqualTo(NOW.plus(Integer.MAX_VALUE, ChronoUnit.MINUTES));
        clock.set(at("21:45:00.000001"));
        updater.refreshAll();
        assertThat(state(own)).isEqualTo(PlaceState.scheduled(PlaceStatus.CLOSING_SOON));
    }

    @ParameterizedTest
    @CsvSource({"09:59:59,CLOSED", "21:45:00.000001,CLOSING_SOON", "22:00:00,CLOSED"})
    void rejectionCommitsTimeRefreshEvenWhenSchedulerHasNotRun(String time, PlaceStatus expected) throws Exception {
        clock.set(at(time));
        pause("{}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_PAUSE_NOT_ALLOWED"));
        // Читаем отдельным соединением после HTTP-ответа: обновление действительно зафиксировано.
        assertThat(state(own)).isEqualTo(PlaceState.scheduled(expected));
    }

    @Test
    void pauseAtExactAcceptanceBoundaryIsAllowedButRepeatAfterItClearsPause() throws Exception {
        clock.set(at("21:45:00"));
        pause("{}").andExpect(status().isOk());
        clock.set(at("21:45:00.000001"));
        pause("{}").andExpect(status().isConflict());
        assertThat(state(own)).isEqualTo(PlaceState.scheduled(PlaceStatus.CLOSING_SOON));
    }

    @ParameterizedTest
    @CsvSource({"12:01:00,OPEN", "21:45:00,OPEN", "21:45:01,CLOSING_SOON", "22:00:00,CLOSED"})
    void resumeUsesScheduleAndIsIdempotent(String time, PlaceStatus expected) throws Exception {
        pause("{\"pause_minutes\":60}").andExpect(status().isOk());
        clock.set(at(time));
        for (int attempt = 0; attempt < 2; attempt++) {
            var response = mvc.perform(manager("resume", own))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(expected.name()))
                    .andReturn()
                    .getResponse();
            assertThat(json.readTree(response.getContentAsString())
                            .get("paused_until")
                            .isNull())
                    .isTrue();
            assertThat(state(own)).isEqualTo(PlaceState.scheduled(expected));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"pause_minutes\":2147483647}"})
    void pauseDoesNotSurviveApplicationDowntimeUntilNextWorkingDay(String body) throws Exception {
        pause(body).andExpect(status().isOk());
        clock.set(NOW.plusSeconds(86400));
        updater.refreshAll();
        assertThat(state(own)).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
    }

    @Test
    void legacyPauseWithoutStartDateIsClearedAndEachPlaceUsesItsSchedule() {
        jdbc.update("UPDATE places SET status = 'PAUSED' WHERE id = ?", own);
        jdbc.update("UPDATE places SET closing_time = '11:00' WHERE id = ?", foreign);
        updater.refreshAll();
        assertThat(state(own)).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
        assertThat(state(foreign)).isEqualTo(PlaceState.scheduled(PlaceStatus.CLOSED));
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
                "{\"pause_minutes\":0}",
                "{\"pause_minutes\":-1}",
                "{\"pause_minutes\":1.5}",
                "{\"pause_minutes\":1.0}",
                "{\"pause_minutes\":1e0}",
                "{\"pause_minutes\":\"20\"}",
                "{\"pause_minutes\":\"\"}",
                "{\"pause_minutes\":true}",
                "{\"pause_minutes\":[]}",
                "{\"pause_minutes\":{}}",
                "{\"pause_minutes\":2147483648}",
                "{\"pauseMinutes\":20}",
                "{\"is_paused\":false}",
                "{\"reason\":\"Уборка\"}",
                "{\"pause_minutes\":20,\"pauseMinutes\":40}",
                "{\"pause_minutes\":null,\"extra\":null}",
                "{\"extra\":false,\"pause_minutes\":20}"
            })
    void invalidBodiesReturnValidationErrorWithoutChangingState(String body) throws Exception {
        pause(body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(state(own)).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
    }

    @ParameterizedTest
    @ValueSource(strings = {"pause", "resume"})
    void onlyManagerOfOwnPlaceCanOperate(String command) throws Exception {
        mvc.perform(request(command, own))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_FAILED"));
        mvc.perform(request(command, own).header(HttpHeaders.AUTHORIZATION, "Bearer broken"))
                .andExpect(status().isUnauthorized());
        mvc.perform(request(command, own).header(HttpHeaders.AUTHORIZATION, "Bearer " + token("COOK", own)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(manager(command, foreign)).andExpect(status().isForbidden());
        mvc.perform(request(command, Long.MAX_VALUE)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token("MANAGER", Long.MAX_VALUE)))
                .andExpect(status().isForbidden());
        assertThat(state(own)).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
    }

    @Test
    void serviceMethodsAlsoEnforceRoleAndPlace() {
        try {
            SecurityContextHolder.clearContext();
            assertThatThrownBy(() -> service.pause(own, null))
                    .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
            authenticate(EmployeeRole.COOK, own);
            assertThatThrownBy(() -> service.pause(own, null)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> service.resume(own)).isInstanceOf(AccessDeniedException.class);
            authenticate(EmployeeRole.MANAGER, foreign);
            assertThatThrownBy(() -> service.pause(own, null)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> service.resume(own)).isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void concurrentPausesWaitForCheckoutShareLockAndOnlyOneSucceeds() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2);
                var connection = dataSource.getConnection()) {
            lock(connection, "SHARE", own);
            var firstRequest = manager("pause", own);
            var secondRequest = manager("pause", own);
            var first = executor.submit(
                    () -> mvc.perform(firstRequest).andReturn().getResponse().getStatus());
            var second = executor.submit(
                    () -> mvc.perform(secondRequest).andReturn().getResponse().getStatus());
            awaitBlocked(2);
            assertThat(state(own)).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
            connection.commit();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(state(own)).isEqualTo(new PlaceState(PlaceStatus.PAUSED, null, NOW));
        }
    }

    @Test
    void timeIsReadAfterLockWaitAndRejectionStillPersistsClosing() throws Exception {
        clock.set(at("21:44:59"));
        try (var executor = Executors.newSingleThreadExecutor();
                var connection = dataSource.getConnection()) {
            lock(connection, "UPDATE", own);
            var request = manager("pause", own);
            var result = executor.submit(
                    () -> mvc.perform(request).andReturn().getResponse().getStatus());
            awaitBlocked(1);
            clock.set(at("21:45:01"));
            connection.commit();
            assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(409);
            assertThat(state(own)).isEqualTo(PlaceState.scheduled(PlaceStatus.CLOSING_SOON));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"SHARE", "UPDATE"})
    void updaterSkipsLockedPlaceAndRetriesItOnNextPass(String lockMode) throws Exception {
        var ids = jdbc.queryForList("SELECT id FROM places ORDER BY id", Long.class);
        long first = ids.get(0);
        long second = ids.get(1);
        var expiredPause = new PlaceState(PlaceStatus.PAUSED, NOW, NOW.minusSeconds(60));
        jdbc.update(
                "UPDATE places SET status = 'PAUSED', pause_started_at = ?, paused_until = ?",
                Timestamp.from(expiredPause.pauseStartedAt()),
                Timestamp.from(expiredPause.pausedUntil()));
        try (var executor = Executors.newSingleThreadExecutor();
                var connection = dataSource.getConnection()) {
            lock(connection, lockMode, first);
            try {
                executor.submit(updater::refreshAll).get(5, TimeUnit.SECONDS);
                assertThat(state(first)).isEqualTo(expiredPause);
                assertThat(state(second)).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
            } finally {
                connection.rollback();
            }
            updater.refreshAll();
            assertThat(state(first)).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
            assertThat(state(second)).isEqualTo(PlaceState.scheduled(PlaceStatus.OPEN));
        }
    }

    private void lock(Connection connection, String mode, long placeId) throws Exception {
        connection.setAutoCommit(false);
        try (var statement = connection.prepareStatement("SELECT id FROM places WHERE id = ? FOR " + mode)) {
            statement.setLong(1, placeId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new AssertionError("Точка для блокировки не найдена, id=" + placeId);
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

    private PlaceState state(long placeId) {
        return jdbc.queryForObject(
                "SELECT status, paused_until, pause_started_at FROM places WHERE id = ?",
                (rs, row) -> new PlaceState(
                        PlaceStatus.valueOf(rs.getString("status")),
                        rs.getTimestamp("paused_until") == null
                                ? null
                                : rs.getTimestamp("paused_until").toInstant(),
                        rs.getTimestamp("pause_started_at") == null
                                ? null
                                : rs.getTimestamp("pause_started_at").toInstant()),
                placeId);
    }

    private String snapshot(String table) {
        return jdbc.queryForObject(
                "SELECT jsonb_agg(to_jsonb(t) ORDER BY id)::text FROM " + table + " t", String.class);
    }

    private ResultActions pause(String body) throws Exception {
        return mvc.perform(manager("pause", own).content(body));
    }

    private MockHttpServletRequestBuilder manager(String command, long placeId) {
        return request(command, placeId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token("MANAGER", own));
    }

    private MockHttpServletRequestBuilder request(String command, long placeId) {
        return post("/api/v1/business/places/{id}/" + command, placeId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("pause".equals(command) ? "{}" : "");
    }

    private String token(String role, long placeId) {
        return tokens.issue(
                "test-employee",
                Map.of("employee_id", managerId, "role", role, "place_id", placeId, "full_name", "Сотрудник"));
    }

    private void authenticate(EmployeeRole role, long placeId) {
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        new EmployeePrincipal(1L, role, placeId, "Сотрудник"),
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + role.name()))));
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
