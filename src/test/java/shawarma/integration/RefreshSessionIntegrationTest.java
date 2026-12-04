package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import shawarma.support.MutableClock;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({PostgresTestConfiguration.class, RefreshSessionIntegrationTest.ClockConfiguration.class})
class RefreshSessionIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-04T09:00:00Z");
    private static final String CUSTOMER = "/api/v1/auth";
    private static final String EMPLOYEE = "/api/v1/business/auth";
    private static final String CUSTOMER_COOKIE = "__Host-shawarma_customer_refresh";
    private static final String EMPLOYEE_COOKIE = "__Host-shawarma_employee_refresh";
    private static final String ACCESS_TOKEN = "access_token";
    private static final String HEADER = "X-Auth-Request";
    private static final String REFRESH_PATH = "/refresh";
    private static final String LOGOUT = "/logout";
    private static final String NO_STORE = "no-store";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JwtDecoder decoder;

    @Autowired
    private MutableClock clock;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void resetClock() {
        clock.set(NOW);
    }

    @Test
    void refreshRequiresHeaderAndCookieAndIsolatesTheTwoScopes() throws Exception {
        var customer = customerLogin();
        var employee = employeeLogin("dev_vuz_cook");
        assertThat(customer.cookie().getName()).isEqualTo(CUSTOMER_COOKIE);
        assertThat(employee.cookie().getName()).isEqualTo(EMPLOYEE_COOKIE);
        mvc.perform(post(CUSTOMER + REFRESH_PATH).cookie(customer.cookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(post(EMPLOYEE + LOGOUT).header(HEADER, "0").cookie(employee.cookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(post(CUSTOMER + REFRESH_PATH)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                "Bearer " + customer.cookie().getValue())
                        .header(HEADER, "1"))
                .andExpect(status().isUnauthorized());
        expectUnauthorized(
                refresh(CUSTOMER, new Cookie(CUSTOMER_COOKIE, employee.cookie().getValue())));
        expectUnauthorized(
                refresh(EMPLOYEE, new Cookie(EMPLOYEE_COOKIE, customer.cookie().getValue())));
        expectUnauthorized(refresh(CUSTOMER, new Cookie(CUSTOMER_COOKIE, "bad-format")));
        expectUnauthorized(refresh(CUSTOMER));
        assertThat(decoder.decode(
                                readTokens(refresh(CUSTOMER, customer.cookie())).accessToken())
                        .getClaimAsString("role"))
                .isEqualTo("ROLE_CUSTOMER");
        assertThat(decoder.decode(
                                readTokens(refresh(EMPLOYEE, employee.cookie())).accessToken())
                        .getClaimAsString("role"))
                .isEqualTo("COOK");
    }

    @Test
    void loginReplacesSessionAndLogoutIsIdempotentEvenAfterAccessExpiry() throws Exception {
        var previous = customerLogin();
        var replaced = customerLogin(previous.cookie());
        assertThat(sessionExpiry(previous.cookie())).isEqualTo(NOW);
        expectUnauthorized(refresh(CUSTOMER, previous.cookie()));

        clock.set(NOW.plusSeconds(899));
        mvc.perform(get("/api/v1/cart").header(HttpHeaders.AUTHORIZATION, "Bearer " + replaced.accessToken()))
                .andExpect(status().isOk());
        clock.set(NOW.plusSeconds(900));
        mvc.perform(get("/api/v1/cart").header(HttpHeaders.AUTHORIZATION, "Bearer " + replaced.accessToken()))
                .andExpect(status().isUnauthorized());

        var result = mvc.perform(post(CUSTOMER + LOGOUT).header(HEADER, "1").cookie(replaced.cookie()))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, NO_STORE))
                .andReturn();
        assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE))
                .startsWith(CUSTOMER_COOKIE + "=")
                .contains("Max-Age=0");
        assertThat(sessionExpiry(replaced.cookie())).isEqualTo(clock.instant());
        mvc.perform(post(CUSTOMER + LOGOUT).header(HEADER, "1")).andExpect(status().isNoContent());
        expectUnauthorized(refresh(CUSTOMER, replaced.cookie()));
    }

    @Test
    void sessionExpiresAtIdleDeadlineAndCannotRotatePastAbsoluteDeadline() throws Exception {
        var idle = customerLogin();
        var active = customerLogin();
        assertThat(active.cookie().getMaxAge()).isEqualTo(604_800);
        for (int days = 6; days <= 24; days += 6) {
            clock.set(NOW.plus(days, ChronoUnit.DAYS));
            active = readTokens(refresh(CUSTOMER, active.cookie()));
        }
        assertThat(active.cookie().getMaxAge()).isEqualTo(518_400);
        clock.set(NOW.plus(29, ChronoUnit.DAYS));
        active = readTokens(refresh(CUSTOMER, active.cookie()));
        assertThat(active.cookie().getMaxAge()).isEqualTo(86_400);
        clock.set(NOW.plus(30, ChronoUnit.DAYS).minusMillis(500));
        active = readTokens(refresh(CUSTOMER, active.cookie()));
        assertThat(active.cookie().getMaxAge()).isEqualTo(1);
        clock.set(NOW.plus(30, ChronoUnit.DAYS));
        expectUnauthorized(refresh(CUSTOMER, active.cookie()));
        clock.set(NOW.plus(7, ChronoUnit.DAYS));
        expectUnauthorized(refresh(CUSTOMER, idle.cookie()));
    }

    @Test
    void concurrentRefreshRotatesOnceAndReplayRevokesTheWholeSession() throws Exception {
        var original = customerLogin();
        var otherSession = customerLogin();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return refresh(CUSTOMER, original.cookie()).andReturn().getResponse();
            });
            var second = executor.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return refresh(CUSTOMER, original.cookie()).andReturn().getResponse();
            });
            start.countDown();
            var responseOne = first.get(10, TimeUnit.SECONDS);
            var responseTwo = second.get(10, TimeUnit.SECONDS);
            assertThat(new int[] {responseOne.getStatus(), responseTwo.getStatus()})
                    .containsExactlyInAnyOrder(200, 401);
            var winner = responseOne.getStatus() == 200 ? responseOne : responseTwo;
            var replacement = requireNonNull(winner.getCookie(CUSTOMER_COOKIE));
            assertThat(replacement.getValue()).isNotEqualTo(original.cookie().getValue());
            expectUnauthorized(refresh(CUSTOMER, replacement));
        }
        refresh(CUSTOMER, otherSession.cookie()).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"role\":\"MANAGER\"}", "{\"is_active\":false}", "{\"password\":\"changed-password\"}"})
    @Transactional
    void employeeSecurityChangesRevokeAllRefreshSessions(String change) throws Exception {
        var first = employeeLogin("dev_vuz_cook");
        var second = employeeLogin("dev_vuz_cook");
        var control = employeeLogin("dev_vuz_manager");
        var cook = decoder.decode(first.accessToken());
        String path =
                "/api/v1/business/places/" + cook.getClaim("place_id") + "/employees/" + cook.getClaim("employee_id");
        mvc.perform(patch(path)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + control.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(change))
                .andExpect(status().isOk());
        expectUnauthorized(refresh(EMPLOYEE, first.cookie()));
        expectUnauthorized(refresh(EMPLOYEE, second.cookie()));
        refresh(EMPLOYEE, control.cookie()).andExpect(status().isOk());
    }

    @Test
    @Transactional
    void employeeRefreshUsesTheCurrentProfileName() throws Exception {
        var employee = employeeLogin("dev_vuz_cook");
        var manager = employeeLogin("dev_vuz_manager");
        var cook = decoder.decode(employee.accessToken());
        String path =
                "/api/v1/business/places/" + cook.getClaim("place_id") + "/employees/" + cook.getClaim("employee_id");
        mvc.perform(patch(path)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + manager.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"full_name\":\"Новое имя\"}"))
                .andExpect(status().isOk());
        var renewed = readTokens(refresh(EMPLOYEE, employee.cookie()));
        assertThat(decoder.decode(renewed.accessToken()).getClaimAsString("full_name"))
                .isEqualTo("Новое имя");
    }

    private IssuedTokens customerLogin(Cookie... previous) throws Exception {
        var request = post(CUSTOMER + "/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"+79000000001\",\"password\":\"shawarma-dev\"}");
        if (previous.length > 0) {
            request.cookie(previous);
        }
        return readTokens(mvc.perform(request));
    }

    private Instant sessionExpiry(Cookie cookie) {
        return jdbc.sql("""
                SELECT s.expires_at
                FROM refresh_sessions s
                JOIN refresh_session_tokens t ON t.session_id = s.id
                WHERE t.token_hash = encode(sha256(convert_to(:token, 'UTF8')), 'hex')
                """)
                .param("token", cookie.getValue())
                .query(OffsetDateTime.class)
                .single()
                .toInstant();
    }

    private IssuedTokens employeeLogin(String username) throws Exception {
        return readTokens(mvc.perform(post(EMPLOYEE + "/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"shawarma-dev\"}")));
    }

    private ResultActions refresh(String scope, Cookie... cookies) throws Exception {
        var request = post(scope + REFRESH_PATH).header(HEADER, "1");
        if (cookies.length > 0) {
            request.cookie(cookies);
        }
        return mvc.perform(request);
    }

    private IssuedTokens readTokens(ResultActions result) throws Exception {
        var response = result.andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, NO_STORE))
                .andExpect(jsonPath("$.token_type").value("Bearer"))
                .andExpect(jsonPath("$.expires_in").value(900))
                .andExpect(jsonPath("$.refresh_token").doesNotExist())
                .andReturn()
                .getResponse();
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE))
                .contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/")
                .doesNotContain("Domain=");
        assertThat(response.getCookies()).hasSize(1);
        var cookie = response.getCookies()[0];
        assertThat(cookie.getValue()).matches("[A-Za-z0-9_-]{43}");
        var accessToken =
                json.readTree(response.getContentAsString()).get(ACCESS_TOKEN).asString();
        return new IssuedTokens(accessToken, cookie);
    }

    private void expectUnauthorized(ResultActions result) throws Exception {
        var response = result.andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, NO_STORE))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_FAILED"))
                .andReturn()
                .getResponse();
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");
    }

    private record IssuedTokens(String accessToken, Cookie cookie) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {

        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(NOW);
        }
    }
}
