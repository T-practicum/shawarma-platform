package shawarma.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import shawarma.business.place.application.PlaceService;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest(properties = "security.admin.password=operator-test-secret")
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({PostgresTestConfiguration.class, AdminOperationsIntegrationTest.FixedClockConfiguration.class})
class AdminOperationsIntegrationTest {

    private static final String ADMIN_HEADER = "X-Admin-Password";
    private static final String ADMIN_PASSWORD = "operator-test-secret";
    private static final String PLACES = "/api/v1/admin/places";
    private static final String MANAGERS = PLACES + "/{placeId}/managers";
    private static final String AUTH_PROFILE = "/api/v1/business/auth/me";
    private static final String CODE_PATH = "$.code";
    private static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    private static final String PLACE_BODY = """
            {"name":"Новая точка","address":"Уфа, ул. Ленина, 1","opening_time":"10:00","closing_time":"22:00"}
            """;
    private static final String MANAGER_BODY = """
            {"username":"new_place_manager","password":"initial-password","full_name":"Иван Иванов"}
            """;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private HikariDataSource dataSource;

    @Autowired
    private PlaceService places;

    @MockitoSpyBean
    private PasswordEncoder passwords;

    private Long createdPlaceId;

    @AfterEach
    void cleanUp() {
        if (createdPlaceId != null) {
            jdbc.update("DELETE FROM employees WHERE place_id = ?", createdPlaceId);
            jdbc.update("DELETE FROM places WHERE id = ?", createdPlaceId);
        }
    }

    @Test
    void createsPlaceAndFirstManagerWhoCanSignIn() throws Exception {
        var place = mvc.perform(authorized(post(PLACES), PLACE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.coordinates").value(org.hamcrest.Matchers.nullValue()))
                .andReturn()
                .getResponse();
        createdPlaceId = json.readTree(place.getContentAsString()).get("id").asLong();
        String publicPlacePath = "/api/v1/business/places/" + createdPlaceId;
        assertThat(place.getHeader(HttpHeaders.LOCATION)).isEqualTo(publicPlacePath);
        mvc.perform(get(publicPlacePath))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Новая точка"))
                .andExpect(jsonPath("$.opening_time").value("10:00"));

        doAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    assertThat(dataSource.getHikariPoolMXBean().getActiveConnections())
                            .isZero();
                    return invocation.callRealMethod();
                })
                .when(passwords)
                .encode(anyString());
        mvc.perform(authorized(post(MANAGERS, createdPlaceId), MANAGER_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("MANAGER"))
                .andExpect(jsonPath("$.is_active").value(true))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.password_hash").doesNotExist());
        assertThat(jdbc.queryForObject(
                        "SELECT password_hash FROM employees WHERE place_id = ?", String.class, createdPlaceId))
                .startsWith("$argon2id$");

        var login = mvc.perform(post("/api/v1/business/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                        {"username":"new_place_manager","password":"initial-password"}
                        """))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        String bearer = "Bearer "
                + json.readTree(login.getContentAsString()).get("access_token").stringValue();
        mvc.perform(get(AUTH_PROFILE).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.place_id").value(createdPlaceId));
        mvc.perform(post(MANAGERS, createdPlaceId).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_FAILED"));

        mvc.perform(authorized(post(MANAGERS, createdPlaceId), MANAGER_BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_USERNAME_ALREADY_REGISTERED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {PLACES, PLACES + "/1/managers"})
    void bothOperationsRequireExactlyOneMatchingHeader(String path) throws Exception {
        mvc.perform(post(path))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "AdminPassword"))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_FAILED"));
        mvc.perform(post(path).header(ADMIN_HEADER, "wrong"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_FAILED"));
        mvc.perform(post(path).header(ADMIN_HEADER, ADMIN_PASSWORD, ADMIN_PASSWORD))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminPasswordDoesNotAuthenticateEmployeeRequests() throws Exception {
        mvc.perform(get(AUTH_PROFILE).header(ADMIN_HEADER, ADMIN_PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
    }

    @Test
    void adminPasswordOnlyGrantsAllowedMethods() throws Exception {
        mvc.perform(get(PLACES).header(ADMIN_HEADER, ADMIN_PASSWORD))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(CODE_PATH).value("ACCESS_DENIED"));
    }

    @Test
    @WithMockUser(roles = "MANAGER")
    void placeServiceEnforcesAdminAuthorityWithoutHttp() {
        assertThatThrownBy(() -> places.createAsAdmin("Точка", "Адрес", LocalTime.NOON, LocalTime.MIDNIGHT))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @WithMockUser(roles = "PLATFORM_ADMIN")
    void placeServiceRejectsMissingOpeningTime() {
        assertThatThrownBy(() -> places.createAsAdmin("Точка", "Адрес", null, LocalTime.NOON))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
    }

    @ParameterizedTest
    @ValueSource(strings = {"9:00", "24:00", "10:00"})
    void invalidScheduleReturnsBadRequest(String closingTime) throws Exception {
        mvc.perform(authorized(post(PLACES), PLACE_BODY.replace("22:00", closingTime)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH).value(VALIDATION_ERROR));
    }

    @ParameterizedTest
    @MethodSource("invalidPlaceFields")
    void placeCreationRejectsInvalidTextAndUnknownFields(String field, String value) throws Exception {
        var body = json.readValue(PLACE_BODY, ObjectNode.class).put(field, value);
        mvc.perform(authorized(post(PLACES), json.writeValueAsString(body)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH).value(VALIDATION_ERROR));
    }

    static Stream<Arguments> invalidPlaceFields() {
        return Stream.of(
                Arguments.of("name", "  "),
                Arguments.of("address", "  "),
                Arguments.of("name", "я".repeat(151)),
                Arguments.of("address", "я".repeat(256)),
                Arguments.of("unknown_field", "неизвестное поле"));
    }

    @Test
    void placeCreationRejectsUnpairedSurrogate() throws Exception {
        mvc.perform(authorized(post(PLACES), PLACE_BODY.replace("Новая точка", "\\uD800")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH).value(VALIDATION_ERROR));
    }

    @ParameterizedTest
    @MethodSource("invalidManagerFields")
    void managerCreationRejectsInvalidCredentials(String field, String value) throws Exception {
        var place = mvc.perform(authorized(post(PLACES), PLACE_BODY))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse();
        createdPlaceId = json.readTree(place.getContentAsString()).get("id").asLong();
        var body = json.readValue(MANAGER_BODY, ObjectNode.class).put(field, value);
        mvc.perform(authorized(post(MANAGERS, createdPlaceId), json.writeValueAsString(body)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH).value(VALIDATION_ERROR));
    }

    static Stream<Arguments> invalidManagerFields() {
        return Stream.of(
                Arguments.of("username", "  "),
                Arguments.of("username", "я".repeat(51)),
                Arguments.of("full_name", "  "),
                Arguments.of("full_name", "я".repeat(101)),
                Arguments.of("password", "я".repeat(65)));
    }

    @Test
    void managerCreationRejectsUnknownPlaceAndRoleInRequest() throws Exception {
        mvc.perform(authorized(post(MANAGERS, Long.MAX_VALUE), MANAGER_BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        String withRole = MANAGER_BODY.replace("}", ",\"role\":\"COOK\"}");
        mvc.perform(authorized(post(MANAGERS, Long.MAX_VALUE), withRole))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH).value(VALIDATION_ERROR));
    }

    private static MockHttpServletRequestBuilder authorized(MockHttpServletRequestBuilder request, String body) {
        return request.header(ADMIN_HEADER, ADMIN_PASSWORD)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfiguration {

        @Bean
        @Primary
        Clock adminTestClock() {
            return Clock.fixed(Instant.parse("2026-11-11T07:00:00Z"), ZoneOffset.UTC);
        }
    }
}
