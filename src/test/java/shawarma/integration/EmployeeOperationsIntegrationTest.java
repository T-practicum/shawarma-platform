package shawarma.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.support.MutableClock;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

/** Изменения фиксируются настоящими транзакциями; состояние проверяется отдельным чтением БД. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({PostgresTestConfiguration.class, EmployeeOperationsIntegrationTest.ClockConfiguration.class})
class EmployeeOperationsIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-11-11T07:00:00.123456Z");
    private static final String ME = "/api/v1/business/auth/me";
    private static final String LOGIN_PATH = "/api/v1/business/auth/login";
    private static final String INITIAL_HASH =
            "$argon2id$v=19$m=12288,t=3,p=1$EPpf80Zru7NLetfdJRHNxg$ysxl/pXYnsb42ss/r8R5GEaSAOar77a6uikxzAUjv/0";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JwtTokenIssuer tokens;

    @Autowired
    private JwtDecoder decoder;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private MutableClock clock;

    @MockitoSpyBean
    private PasswordEncoder passwords;

    private long own;
    private long foreign;
    private long manager;
    private long cook;
    private long disabled;
    private long foreignManager;
    private long foreignCook;
    private String managerToken;

    @BeforeEach
    void prepare() {
        clock.set(NOW);
        own = insertPlace();
        foreign = insertPlace();
        manager = insertEmployee(own, "manager", "MANAGER", true);
        cook = insertEmployee(own, "cook", "COOK", true);
        disabled = insertEmployee(own, "disabled", "COOK", false);
        foreignManager = insertEmployee(foreign, "manager", "MANAGER", true);
        foreignCook = insertEmployee(foreign, "cook", "COOK", true);
        managerToken = token(manager, "MANAGER", own);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM employees WHERE place_id IN (?, ?)", own, foreign);
        jdbc.update("DELETE FROM places WHERE id IN (?, ?)", own, foreign);
    }

    @Test
    void currentProfileReadsFreshRowAndDoesNotExposeCredentialsOrReplaceToken() throws Exception {
        jdbc.update(
                "UPDATE employees SET full_name = 'Новое имя', role = 'COOK', place_id = ? WHERE id = ?",
                foreign,
                manager);
        var response = perform(get(ME), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(manager))
                .andExpect(jsonPath("$.place_id").value(foreign))
                .andExpect(jsonPath("$.full_name").value("Новое имя"))
                .andExpect(jsonPath("$.role").value("COOK"))
                .andExpect(jsonPath("$.is_active").value(true))
                .andExpect(jsonPath("$.created_at").value(NOW.toString()))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.password_hash").doesNotExist())
                .andExpect(header().doesNotExist(HttpHeaders.AUTHORIZATION))
                .andReturn()
                .getResponse();
        assertThat(json.readTree(response.getContentAsString()).size()).isEqualTo(7);
        assertThat(decoder.decode(managerToken).getClaimAsString("role")).isEqualTo("MANAGER");
        assertThat(decoder.decode(managerToken).getClaimAsString("full_name")).isEqualTo("Имя из JWT");
    }

    @Test
    void createsEmployeeWithArgon2AndListsOnlyOwnEmployeesIncludingDisabledInIdOrder() throws Exception {
        String password = "  пароль с пробелами  ";
        var response = perform(
                        post(employeesPath(own)), createBody(username("new"), password, "Новый сотрудник", "COOK"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.place_id").value(own))
                .andExpect(jsonPath("$.username").value(username("new")))
                .andExpect(jsonPath("$.full_name").value("Новый сотрудник"))
                .andExpect(jsonPath("$.role").value("COOK"))
                .andExpect(jsonPath("$.is_active").value(true))
                .andExpect(jsonPath("$.created_at").value(NOW.toString()))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.password_hash").doesNotExist())
                .andReturn()
                .getResponse();
        var profile = json.readTree(response.getContentAsString());
        long id = profile.get("id").asLong();
        assertThat(profile.size()).isEqualTo(7);
        assertThat(response.getHeader(HttpHeaders.LOCATION)).isEqualTo(employeesPath(own) + "/" + id);
        String hash = storedHash(id);
        assertThat(hash).startsWith("$argon2id$v=19$m=12288,t=3,p=1$").isNotEqualTo(password);
        assertThat(passwords.matches(password, hash)).isTrue();
        assertThat(passwords.matches(password.strip(), hash)).isFalse();
        assertThat(jdbc.queryForObject("SELECT created_at FROM employees WHERE id = ?", Timestamp.class, id)
                        .toInstant())
                .isEqualTo(NOW);

        perform(get(employeesPath(own)), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[0].id").value(manager))
                .andExpect(jsonPath("$[1].id").value(cook))
                .andExpect(jsonPath("$[2].id").value(disabled))
                .andExpect(jsonPath("$[2].is_active").value(false))
                .andExpect(jsonPath("$[3].id").value(id))
                .andExpect(jsonPath("$[*].password_hash").isEmpty());
        String createdToken = login(username("new"), password);
        mvc.perform(bearer(get(ME), createdToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
    }

    @Test
    void partialUpdatesPreserveOmittedFieldsAndSupportPasswordResetDisablingAndRestoring() throws Exception {
        perform(patch(employeePath(cook)), "{\"full_name\":\"Новое имя\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.full_name").value("Новое имя"))
                .andExpect(jsonPath("$.username").value(employeeUsername(own, "cook")))
                .andExpect(jsonPath("$.role").value("COOK"))
                .andExpect(jsonPath("$.is_active").value(true))
                .andExpect(jsonPath("$.created_at").value(NOW.toString()));
        assertThat(storedHash(cook)).isEqualTo(INITIAL_HASH);

        perform(patch(employeePath(cook)), "{\"role\":\"MANAGER\",\"is_active\":false,\"password\":\"new-password\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.full_name").value("Новое имя"))
                .andExpect(jsonPath("$.role").value("MANAGER"))
                .andExpect(jsonPath("$.is_active").value(false))
                .andExpect(jsonPath("$.password_hash").doesNotExist());
        String hash = storedHash(cook);
        assertThat(hash).startsWith("$argon2id$").isNotEqualTo(INITIAL_HASH);
        assertThat(passwords.matches("new-password", hash)).isTrue();
        mvc.perform(loginRequest(employeeUsername(own, "cook"), "new-password"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_FAILED"));
        perform(patch(employeePath(cook)), "{\"is_active\":true}").andExpect(status().isOk());
        String newToken = login(employeeUsername(own, "cook"), "new-password");
        assertThat(decoder.decode(newToken).getClaimAsString("role")).isEqualTo("MANAGER");
        assertThat(decoder.decode(newToken).getClaimAsString("full_name")).isEqualTo("Новое имя");
        mvc.perform(bearer(get(employeesPath(own)), newToken)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"is_active\":false", "\"role\":\"COOK\""})
    void selfLockoutRejectsAllChangesAtomically(String forbiddenChange) throws Exception {
        String before = snapshot(manager);
        perform(
                        patch(employeePath(manager)),
                        "{\"full_name\":\"Не сохранять\",\"password\":\"new-password\"," + forbiddenChange + "}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED"));
        assertThat(snapshot(manager)).isEqualTo(before);
    }

    @Test
    void managerCanChangeOwnNameAndPasswordWithoutChangingRoleOrActivity() throws Exception {
        perform(
                        patch(employeePath(manager)),
                        "{\"full_name\":\"Менеджер и повар\",\"password\":\"changed\",\"role\":\"MANAGER\",\"is_active\":true}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("MANAGER"));
        perform(get(ME), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.full_name").value("Менеджер и повар"));
        String updatedToken = login(employeeUsername(own, "manager"), "changed");
        mvc.perform(bearer(get("/api/v1/kitchen/orders").param("place_id", Long.toString(own)), updatedToken))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "null",
                "[]",
                "{\"full_name\":null}",
                "{\"role\":null}",
                "{\"is_active\":null}",
                "{\"password\":null}",
                "{\"username\":\"new\"}",
                "{\"place_id\":1}",
                "{\"unknown\":1}",
                "{\"full_name\":42}",
                "{\"role\":0}",
                "{\"role\":\"OWNER\"}",
                "{\"is_active\":\"false\"}",
                "{\"is_active\":0}",
                "{\"password\":42}",
                "{\"full_name\":\"\"}"
            })
    void invalidPatchDoesNotChangeEmployee(String body) throws Exception {
        String before = snapshot(cook);
        perform(patch(employeePath(cook)), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(snapshot(cook)).isEqualTo(before);
        verify(passwords, never()).encode(any());
    }

    @ParameterizedTest
    @MethodSource("invalidCreateFields")
    void createRejectsNullsUnknownFieldsAndWrongJsonTypesBeforeHashing(String field, Object value) throws Exception {
        Map<String, Object> fields = new LinkedHashMap<>(
                Map.of("username", username("new"), "password", "password", "full_name", "Сотрудник", "role", "COOK"));
        fields.put(field, value);
        perform(post(employeesPath(own)), json.writeValueAsString(fields))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(employeeCount()).isEqualTo(3);
        verify(passwords, never()).encode(any());
    }

    static Stream<Arguments> invalidCreateFields() {
        return Stream.of(
                Arguments.of("username", null),
                Arguments.of("password", null),
                Arguments.of("full_name", null),
                Arguments.of("role", null),
                Arguments.of("username", 123),
                Arguments.of("password", false),
                Arguments.of("full_name", List.of("Имя")),
                Arguments.of("role", 0),
                Arguments.of("role", "OWNER"),
                Arguments.of("username", ""),
                Arguments.of("full_name", ""),
                Arguments.of("is_active", false),
                Arguments.of("place_id", 1),
                Arguments.of("id", 1),
                Arguments.of("created_at", NOW.toString()),
                Arguments.of("unknown", true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"username", "password", "full_name", "role"})
    void createRequiresEveryDeclaredField(String missingField) throws Exception {
        Map<String, Object> fields = new LinkedHashMap<>(
                Map.of("username", username("new"), "password", "password", "full_name", "Сотрудник", "role", "COOK"));
        fields.remove(missingField);
        perform(post(employeesPath(own)), json.writeValueAsString(fields))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(employeeCount()).isEqualTo(3);
        verify(passwords, never()).encode(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\\uD800", "\\uDC00", "\\uD800A", "A\\uDC00"})
    void invalidUnicodeOrEmptyPasswordsAreRejectedBeforeHashing(String escapedPassword) throws Exception {
        String before = snapshot(cook);
        String passwordField = "\"password\":\"" + escapedPassword + "\"";
        perform(
                        post(employeesPath(own)),
                        "{\"username\":\"" + username("new") + "\",\"full_name\":\"Имя\",\"role\":\"COOK\","
                                + passwordField + "}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        perform(patch(employeePath(cook)), "{\"full_name\":\"Не сохранять\"," + passwordField + "}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(employeeCount()).isEqualTo(3);
        assertThat(snapshot(cook)).isEqualTo(before);
        verify(passwords, never()).encode(any());
    }

    @Test
    void unicodeLengthsCountCodePointsAndWhitespaceIsPreserved() throws Exception {
        String username = "🙂".repeat(50);
        String name = "🙂".repeat(100);
        String password = "🙂".repeat(64);
        var created = perform(post(employeesPath(own)), createBody(username, password, name, "MANAGER"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value(username))
                .andExpect(jsonPath("$.full_name").value(name))
                .andReturn()
                .getResponse();
        long id = json.readTree(created.getContentAsString()).get("id").asLong();
        assertThat(passwords.matches(password, storedHash(id))).isTrue();
        String createdToken = login(username, password);
        mvc.perform(bearer(get(ME), createdToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.full_name").value(name));
        perform(patch(employeePath(cook)), json.writeValueAsString(Map.of("full_name", name)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.full_name").value(name));
        perform(post(employeesPath(own)), createBody(" ", " ", " ", "COOK"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value(" "))
                .andExpect(jsonPath("$.full_name").value(" "));
        String whitespaceToken = login(" ", " ");
        assertThat(decoder.decode(whitespaceToken).getSubject()).isEqualTo(" ");
        assertThat(decoder.decode(whitespaceToken).getClaimAsString("full_name"))
                .isEqualTo(" ");
        mvc.perform(bearer(get(ME), whitespaceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(" "))
                .andExpect(jsonPath("$.full_name").value(" "));
        perform(patch(employeePath(cook)), "{\"full_name\":\"  Имя  с пробелами  \"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.full_name").value("  Имя  с пробелами  "));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"\\uD800", "\\uDC00", "\\uD800A", "A\\uDC00", "\\uD800\\uD800", "\\uDC00\\uD800", "\\u0000"})
    void invalidUsernameOrNameIsRejectedWithoutChangingEmployees(String escapedText) throws Exception {
        String before = snapshot(cook);
        perform(
                        post(employeesPath(own)),
                        "{\"username\":\"" + escapedText
                                + "\",\"full_name\":\"Имя\",\"password\":\"password\",\"role\":\"COOK\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        perform(
                        post(employeesPath(own)),
                        "{\"username\":\"" + username("new") + "\",\"full_name\":\"" + escapedText
                                + "\",\"password\":\"password\",\"role\":\"COOK\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        perform(
                        patch(employeePath(cook)),
                        "{\"full_name\":\"" + escapedText + "\",\"is_active\":false,\"password\":\"changed\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(post(LOGIN_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + escapedText + "\",\"password\":\"password\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(employeeCount()).isEqualTo(3);
        assertThat(snapshot(cook)).isEqualTo(before);
        verify(passwords, never()).encode(any());
        verify(passwords, never()).matches(any(), any());
    }

    @Test
    void nullCharacterInPasswordIsPreservedDuringCreationResetAndLogin() throws Exception {
        String password = "before\0after";
        var response = perform(post(employeesPath(own)), createBody(username("nul_password"), password, "Имя", "COOK"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse();
        long id = json.readTree(response.getContentAsString()).get("id").asLong();
        assertThat(passwords.matches(password, storedHash(id))).isTrue();
        assertThat(passwords.matches("beforeafter", storedHash(id))).isFalse();
        login(username("nul_password"), password);
        perform(patch(employeePath(cook)), json.writeValueAsString(Map.of("password", password)))
                .andExpect(status().isOk());
        assertThat(passwords.matches(password, storedHash(cook))).isTrue();
        login(employeeUsername(own, "cook"), password);
    }

    @Test
    void valuesAboveUnicodeLimitsDoNotChangeOrCreateEmployeesAndAreNotHashed() throws Exception {
        String before = snapshot(cook);
        for (var invalid : List.of(
                Map.of("username", "🙂".repeat(51)),
                Map.of("full_name", "🙂".repeat(101)),
                Map.of("password", "🙂".repeat(65)))) {
            Map<String, String> fields = new LinkedHashMap<>(Map.of(
                    "username", username("new"), "password", "password", "full_name", "Сотрудник", "role", "COOK"));
            fields.putAll(invalid);
            perform(post(employeesPath(own)), json.writeValueAsString(fields))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
            if (!invalid.containsKey("username")) {
                perform(patch(employeePath(cook)), json.writeValueAsString(invalid))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
            }
        }
        mvc.perform(loginRequest("🙂".repeat(51), "password"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(employeeCount()).isEqualTo(3);
        assertThat(snapshot(cook)).isEqualTo(before);
        verify(passwords, never()).encode(any());
    }

    @Test
    void staffRoutesRequireManagerWhileCurrentProfileAlsoAllowsCook() throws Exception {
        String cookToken = token(cook, "COOK", own);
        String customerToken =
                tokens.issue("customer", Map.of("user_id", 1L, "role", "ROLE_CUSTOMER", "name", "Клиент"));
        for (var route : staffRoutes()) {
            mvc.perform(request(route.method(), route.path())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(route.body()))
                    .andExpect(status().isUnauthorized());
            mvc.perform(bearer(request(route.method(), route.path()).content(route.body()), "broken"))
                    .andExpect(status().isUnauthorized());
            for (String denied : List.of(cookToken, customerToken, token(foreignManager, "MANAGER", foreign))) {
                mvc.perform(bearer(request(route.method(), route.path()).content(route.body()), denied))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            }
        }
        mvc.perform(bearer(get(ME), cookToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(cook));
        mvc.perform(bearer(get(ME), customerToken)).andExpect(status().isForbidden());
        mvc.perform(get(ME)).andExpect(status().isUnauthorized());
        perform(delete(employeePath(cook)), "").andExpect(status().isForbidden());
        assertThat(employeeCount()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"disabled", "missing", "demoted", "moved"})
    void currentAccountRestrictsStaffManagementButOtherRoutesKeepJwtSemantics(String change) throws Exception {
        switch (change) {
            case "disabled" -> jdbc.update("UPDATE employees SET is_active = false WHERE id = ?", manager);
            case "missing" -> jdbc.update("DELETE FROM employees WHERE id = ?", manager);
            case "demoted" -> jdbc.update("UPDATE employees SET role = 'COOK' WHERE id = ?", manager);
            case "moved" -> jdbc.update("UPDATE employees SET place_id = ? WHERE id = ?", foreign, manager);
            default -> throw new IllegalArgumentException(change);
        }
        boolean inactive = "disabled".equals(change) || "missing".equals(change);
        for (var route : staffRoutes()) {
            perform(request(route.method(), route.path()), route.body())
                    .andExpect(status().is(inactive ? 401 : 403))
                    .andExpect(jsonPath("$.code").value(inactive ? "AUTHENTICATION_FAILED" : "ACCESS_DENIED"));
        }
        perform(get(ME), "").andExpect(status().is(inactive ? 401 : 200));
        perform(get("/api/v1/business/places/" + own + "/menu"), "").andExpect(status().isOk());
        perform(get(employeesPath(Long.MAX_VALUE)), "").andExpect(status().isForbidden());
    }

    @Test
    void resourceChecksDistinguishForeignEmployeeMissingEmployeeAndInvalidIds() throws Exception {
        perform(patch(employeePath(foreignCook)), "{\"full_name\":\"Имя\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        perform(patch(employeePath(Long.MAX_VALUE)), "{\"full_name\":\"Имя\"}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        perform(get(employeesPath(Long.MAX_VALUE)), "").andExpect(status().isForbidden());
        for (String invalidId : List.of("not-an-id", "9223372036854775808")) {
            perform(get("/api/v1/business/places/" + invalidId + "/employees"), "")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
            perform(patch(employeesPath(own) + "/" + invalidId), "{\"full_name\":\"Имя\"}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
    }

    @Test
    void usernameConflictIncludesDisabledAndForeignEmployees() throws Exception {
        for (String username : List.of(employeeUsername(own, "disabled"), employeeUsername(foreign, "cook"))) {
            perform(post(employeesPath(own)), createBody(username, "password", "Имя", "COOK"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("EMPLOYEE_USERNAME_ALREADY_REGISTERED"));
        }
        assertThat(employeeCount()).isEqualTo(3);
    }

    @Test
    void concurrentCreationAcrossPlacesReturnsOneCreatedEmployeeAndOneUsernameConflict() throws Exception {
        var ready = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
                    ready.countDown();
                    if (!release.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("Создание не дождалось второго запроса");
                    }
                    return invocation.callRealMethod();
                })
                .when(passwords)
                .encode("parallel-password");
        String username = username("parallel");
        String body = createBody(username, "parallel-password", "Сотрудник", "COOK");
        var ownRequest = bearer(post(employeesPath(own)).content(body), managerToken);
        var foreignRequest =
                bearer(post(employeesPath(foreign)).content(body), token(foreignManager, "MANAGER", foreign));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first =
                    executor.submit(() -> mvc.perform(ownRequest).andReturn().getResponse());
            var second = executor.submit(
                    () -> mvc.perform(foreignRequest).andReturn().getResponse());
            try {
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            } finally {
                release.countDown();
            }
            var responses = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertThat(responses.stream().map(response -> response.getStatus()).toList())
                    .containsExactlyInAnyOrder(201, 409);
            var conflict = responses.stream()
                    .filter(response -> response.getStatus() == 409)
                    .findFirst()
                    .orElseThrow();
            assertThat(json.readTree(conflict.getContentAsString()).get("code").asString())
                    .isEqualTo("EMPLOYEE_USERNAME_ALREADY_REGISTERED");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM employees WHERE username = ?", Integer.class, username))
                .isEqualTo(1);
    }

    @Test
    void concurrentPartialUpdatesPreserveBothChanges() throws Exception {
        long secondManager = insertEmployee(own, "second_manager", "MANAGER", true);
        try (var executor = Executors.newFixedThreadPool(2);
                var connection = dataSource.getConnection()) {
            lock(connection, cook);
            try {
                var firstRequest =
                        bearer(patch(employeePath(cook)).content("{\"full_name\":\"Новое имя\"}"), managerToken);
                var secondRequest = bearer(
                        patch(employeePath(cook)).content("{\"is_active\":false}"),
                        token(secondManager, "MANAGER", own));
                var first = executor.submit(() ->
                        mvc.perform(firstRequest).andReturn().getResponse().getStatus());
                var second = executor.submit(() ->
                        mvc.perform(secondRequest).andReturn().getResponse().getStatus());
                awaitBlocked(2);
                connection.commit();
                assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                        .containsOnly(200);
            } finally {
                connection.rollback();
            }
        }
        assertThat(jdbc.queryForObject("SELECT full_name FROM employees WHERE id = ?", String.class, cook))
                .isEqualTo("Новое имя");
        assertThat(jdbc.queryForObject("SELECT is_active FROM employees WHERE id = ?", Boolean.class, cook))
                .isFalse();
        assertThat(storedHash(cook)).isEqualTo(INITIAL_HASH);
    }

    @Test
    void managerDisabledWhileRequestWaitsCannotApplyChanges() throws Exception {
        String before = snapshot(cook);
        try (var executor = Executors.newSingleThreadExecutor();
                var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (var statement =
                        connection.prepareStatement("UPDATE employees SET is_active = false WHERE id = ?")) {
                    statement.setLong(1, manager);
                    statement.executeUpdate();
                }
                var request =
                        bearer(patch(employeePath(cook)).content("{\"full_name\":\"Не сохранять\"}"), managerToken);
                var response =
                        executor.submit(() -> mvc.perform(request).andReturn().getResponse());
                awaitBlocked(1);
                connection.commit();
                var result = response.get(10, TimeUnit.SECONDS);
                assertThat(result.getStatus()).isEqualTo(401);
                assertThat(json.readTree(result.getContentAsString())
                                .get("code")
                                .asString())
                        .isEqualTo("AUTHENTICATION_FAILED");
            } finally {
                connection.rollback();
            }
        }
        assertThat(snapshot(cook)).isEqualTo(before);
    }

    @Test
    void creationReadsClockAfterWaitingForManagerLock() throws Exception {
        Instant afterWait = NOW.plusSeconds(10);
        try (var executor = Executors.newSingleThreadExecutor();
                var connection = dataSource.getConnection()) {
            lock(connection, manager);
            try {
                var request = bearer(
                        post(employeesPath(own)).content(createBody(username("new"), "password", "Имя", "COOK")),
                        managerToken);
                var response =
                        executor.submit(() -> mvc.perform(request).andReturn().getResponse());
                awaitBlocked(1);
                clock.set(afterWait);
                connection.commit();
                var result = response.get(10, TimeUnit.SECONDS);
                assertThat(result.getStatus()).isEqualTo(201);
                assertThat(json.readTree(result.getContentAsString())
                                .get("created_at")
                                .asString())
                        .isEqualTo(afterWait.toString());
            } finally {
                connection.rollback();
            }
        }
    }

    private record Route(HttpMethod method, String path, String body) {}

    private List<Route> staffRoutes() {
        return List.of(
                new Route(HttpMethod.GET, employeesPath(own), ""),
                new Route(HttpMethod.POST, employeesPath(own), createBody(username("new"), "password", "Имя", "COOK")),
                new Route(HttpMethod.PATCH, employeePath(cook), "{\"full_name\":\"Новое имя\"}"));
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(bearer(request.content(body), managerToken));
    }

    private MockHttpServletRequestBuilder bearer(MockHttpServletRequestBuilder request, String token) {
        return request.contentType(MediaType.APPLICATION_JSON).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private String token(long employeeId, String role, long placeId) {
        return tokens.issue(
                "employee",
                Map.of("employee_id", employeeId, "role", role, "place_id", placeId, "full_name", "Имя из JWT"));
    }

    private String createBody(String username, String password, String name, String role) {
        return json.writeValueAsString(
                Map.of("username", username, "password", password, "full_name", name, "role", role));
    }

    private MockHttpServletRequestBuilder loginRequest(String username, String password) {
        return post(LOGIN_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", username, "password", password)));
    }

    private String login(String username, String password) throws Exception {
        var result = mvc.perform(loginRequest(username, password))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        return json.readTree(result.getContentAsString()).get("access_token").asString();
    }

    private String employeesPath(long placeId) {
        return "/api/v1/business/places/" + placeId + "/employees";
    }

    private String employeePath(long employeeId) {
        return employeesPath(own) + "/" + employeeId;
    }

    private String username(String suffix) {
        return employeeUsername(own, suffix);
    }

    private String employeeUsername(long placeId, String suffix) {
        return "employee_test_" + placeId + "_" + suffix;
    }

    private int employeeCount() {
        return jdbc.queryForObject("SELECT count(*) FROM employees WHERE place_id = ?", Integer.class, own);
    }

    private String storedHash(long id) {
        return jdbc.queryForObject("SELECT password_hash FROM employees WHERE id = ?", String.class, id);
    }

    private String snapshot(long id) {
        return jdbc.queryForObject("SELECT row_to_json(e)::text FROM employees e WHERE id = ?", String.class, id);
    }

    private long insertPlace() {
        return jdbc.queryForObject("""
				INSERT INTO places (name, address, status, opening_time, closing_time, created_at)
				VALUES ('Тест', 'Адрес', 'OPEN', '10:00', '22:00', ?) RETURNING id
				""", Long.class, Timestamp.from(NOW));
    }

    private long insertEmployee(long placeId, String suffix, String role, boolean active) {
        return jdbc.queryForObject(
                """
				INSERT INTO employees (place_id, username, password_hash, full_name, role, is_active, created_at)
				VALUES (?, ?, ?, 'Сотрудник', ?, ?, ?) RETURNING id
				""",
                Long.class,
                placeId,
                employeeUsername(placeId, suffix),
                INITIAL_HASH,
                role,
                active,
                Timestamp.from(NOW));
    }

    private void lock(Connection connection, long employeeId) throws Exception {
        connection.setAutoCommit(false);
        try (var statement = connection.prepareStatement("SELECT id FROM employees WHERE id = ? FOR UPDATE")) {
            statement.setLong(1, employeeId);
            statement.executeQuery().close();
        }
    }

    private void awaitBlocked(int count) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            int blocked = jdbc.queryForObject("""
					SELECT count(*) FROM pg_stat_activity
					WHERE datname = current_database() AND wait_event_type = 'Lock' AND query LIKE '%employees%'
					""", Integer.class);
            if (blocked >= count) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Операции не дождались блокировки сотрудников");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {
        @Bean
        @Primary
        MutableClock employeeClock() {
            return new MutableClock(NOW);
        }
    }
}
