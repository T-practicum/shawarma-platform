package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.auth.persistence.EmployeeRepository;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "security.admin.password=")
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({
    PostgresTestConfiguration.class,
    SecurityIntegrationTest.ProbeController.class,
    SecurityIntegrationTest.ProtectedScenarios.class,
    SecurityIntegrationTest.SecurityFixtureConfiguration.class
})
@Transactional
class SecurityIntegrationTest {

    private static final String CART_PATH = "/api/v1/cart";
    private static final String DEV_COOK = "dev_vuz_cook";
    private static final String DEV_PASSWORD = "shawarma-dev";
    private static final String DEV_PLACE = "dev_vuz";

    private static final Instant NOW = Instant.parse("2026-11-07T12:00:00Z");
    private static final String LOGIN_PATH = "/api/v1/business/auth/login";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private EmployeeRepository employees;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JwtDecoder decoder;

    @Autowired
    private JwtTokenIssuer tokens;

    @Autowired
    private HikariDataSource dataSource;

    @MockitoSpyBean
    private PasswordEncoder passwords;

    @ParameterizedTest
    @ValueSource(strings = {"", "attempted-admin-password"})
    void adminOperationsStayClosedWhenPasswordIsUnset(String suppliedPassword) throws Exception {
        mvc.perform(post("/api/v1/admin/places").header("X-Admin-Password", suppliedPassword))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_FAILED"));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void passwordCheckDoesNotHoldTransactionOrDatabaseConnection() throws Exception {
        doAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    assertThat(dataSource.getHikariPoolMXBean().getActiveConnections())
                            .isZero();
                    return invocation.callRealMethod();
                })
                .when(passwords)
                .matches(any(), any());

        login(DEV_COOK, DEV_PASSWORD);
        expectError(loginRequest("missing", DEV_PASSWORD), 401);
        customerLogin("+79000000001", DEV_PASSWORD);
        expectError(customerLoginRequest("+79999999999", DEV_PASSWORD), 401);
        verify(passwords, times(4)).matches(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {DEV_COOK, "dev_vuz_manager"})
    void loginIssuesContractClaimsAndAuthenticatesEmployee(String username) throws Exception {
        var employee = employees.findByUsername(username).orElseThrow();
        String token = login(username, DEV_PASSWORD);
        Jwt jwt = decoder.decode(token);
        assertThat(jwt.getClaims())
                .containsAllEntriesOf(Map.of(
                        "sub",
                        username,
                        "employee_id",
                        employee.getId(),
                        "role",
                        employee.getRole().name(),
                        "place_id",
                        employee.getPlaceId(),
                        "full_name",
                        employee.getFullName(),
                        "iat",
                        NOW,
                        "exp",
                        NOW.plusSeconds(900)));
        assertThat(jwt.getId()).isNotBlank();
        mvc.perform(bearer(
                        get("/api/v1/kitchen/orders")
                                .param("place_id", employee.getPlaceId().toString()),
                        token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[0].place_id").value(employee.getPlaceId()));
    }

    @Test
    void rejectedCredentialsAndInactiveEmployeeHaveTheSameResponse() throws Exception {
        String expected = expectError(loginRequest("missing", DEV_PASSWORD), 401)
                .andExpect(jsonPath("$.message").value("Неверный логин или пароль"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(expectError(loginRequest(DEV_COOK, "wrong"), 401)
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .isEqualTo(expected);
        jdbc.sql("UPDATE employees SET is_active = false WHERE username = 'dev_vuz_manager'")
                .update();
        assertThat(expectError(loginRequest("dev_vuz_manager", DEV_PASSWORD), 401)
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "я", "🙂"})
    void loginAccepts64UnicodeCharactersAndRejects65BeforeHashing(String character) throws Exception {
        String password = character.repeat(64);
        jdbc.sql("UPDATE employees SET password_hash = :hash WHERE username = 'dev_vuz_cook'")
                .param("hash", passwords.encode(password))
                .update();
        login(DEV_COOK, password);
        expectError(loginRequest(DEV_COOK, password + character), 401);
        expectError(loginRequest("missing", password + character), 401);
        verify(passwords, times(1)).matches(any(), any());
    }

    @ParameterizedTest
    @MethodSource("exactPasswordExamples")
    void loginKeepsSpacesUnicodeAndCharactersBeyond72BytesAndAllowsShortExistingPasswords(
            String password, String changedPassword) throws Exception {
        jdbc.sql("UPDATE employees SET password_hash = :hash WHERE username = 'dev_vuz_cook'")
                .param("hash", passwords.encode(password))
                .update();
        login(DEV_COOK, password);
        expectError(loginRequest(DEV_COOK, changedPassword), 401);
    }

    private static Stream<Arguments> exactPasswordExamples() {
        return Stream.of(
                Arguments.of("x", "y"),
                Arguments.of(" shawarma-dev ", DEV_PASSWORD),
                Arguments.of("я".repeat(36) + "A", "я".repeat(36) + "B"),
                Arguments.of("é", "e\u0301"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{",
                "{}",
                "{\"username\":\"dev_vuz_cook\"}",
                "{\"username\":\"dev_vuz_cook\",\"password\":null}",
                "{\"username\":\"\",\"password\":\"x\"}",
                "{\"username\":\"dev_vuz_cook\",\"password\":\"\"}"
            })
    void invalidLoginBodyUsesValidationError(String body) throws Exception {
        expectError(post(LOGIN_PATH).contentType(MediaType.APPLICATION_JSON).content(body), 400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\\uD800", "\\uDC00", "\\uD800A", "A\\uDC00", "\\uD800\\uD800", "\\uDC00\\uD800"})
    void malformedUnicodeInJsonPasswordUsesValidationErrorBeforeHashing(String escapedPassword) throws Exception {
        for (String username : List.of(DEV_COOK, "missing")) {
            String body = "{\"username\":\"" + username + "\",\"password\":\"" + escapedPassword + "\"}";
            expectError(post(LOGIN_PATH).contentType(MediaType.APPLICATION_JSON).content(body), 400);
        }
        verify(passwords, never()).matches(any(), any());
    }

    @Test
    void publicRoutesAndHealthWorkWithoutToken() throws Exception {
        long place = placeId(DEV_PLACE);
        for (String path : List.of(
                "/api/v1/business/places",
                "/api/v1/business/places/" + place,
                "/api/v1/places/" + place + "/menu",
                "/actuator/health",
                "/actuator/health/liveness",
                "/actuator/health/readiness")) {
            mvc.perform(get(path)).andExpect(status().isOk());
        }
        String prometheus = mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(prometheus).contains("application=\"shawarma\"").contains("jvm_memory_used_bytes");
        expectError(post("/actuator/prometheus"), 401);
        registerCustomerAndLogin();
        expectError(
                get("/error")
                        .with(request -> {
                            request.setDispatcherType(DispatcherType.ERROR);
                            return request;
                        })
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404)
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/missing"),
                404);
    }

    @Test
    void swaggerLoadsYamlContractsWithoutToken() throws Exception {
        mvc.perform(get("/swagger-ui.html"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string(HttpHeaders.LOCATION, "/swagger-ui/index.html"));
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
        mvc.perform(get("/swagger-ui/swagger-ui-bundle.js")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs/swagger-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.urls[*].url")
                        .value(containsInAnyOrder("/v3/api-docs/client_api.yaml", "/v3/api-docs/backend_api.yaml")))
                .andExpect(jsonPath("$['urls.primaryName']").value("Client API"));
        for (String file : List.of("client_api.yaml", "backend_api.yaml", "_common.yaml")) {
            mvc.perform(get("/v3/api-docs/" + file))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("openapi: 3.0.3")));
        }
        mvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
        mvc.perform(get("/v3/api-docs/")).andExpect(status().isNotFound());
        expectError(post("/v3/api-docs/client_api.yaml"), 401);
    }

    @Test
    void bearerIsRequiredAndSessionsDoNotAuthenticateFollowingRequests() throws Exception {
        String path = "/api/v1/kitchen/orders";
        expectError(get(path).accept(MediaType.APPLICATION_XML), 401)
                .andExpect(jsonPath("$.message").value("Необходима аутентификация"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        expectError(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer broken"), 401)
                .andExpect(jsonPath("$.message").value("Необходима аутентификация"));
        var response = mvc.perform(bearer(
                        get(path).param("place_id", placeId(DEV_PLACE).toString()), login(DEV_COOK, DEV_PASSWORD)))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(response.getRequest().getSession(false)).isNull();
        expectError(get(path), 401);
    }

    @Test
    void invalidEmployeeClaimsUseAuthenticationError() throws Exception {
        for (String role : List.of("ADMIN", "COOK")) {
            String token = tokens.issue("cook", Map.of("role", role));
            expectError(bearer(kitchenRequest(), token), 401);
        }
    }

    @Test
    void roleAndPlaceChecksProtectPathQueryAndDatabaseResource() throws Exception {
        String cook = login(DEV_COOK, DEV_PASSWORD);
        String manager = login("dev_vuz_manager", DEV_PASSWORD);
        Long own = placeId(DEV_PLACE);
        Long foreign = placeId("dev_hub");
        long item = jdbc.sql("SELECT min(id) FROM menu_items WHERE place_id = :place")
                .param("place", own)
                .query(Long.class)
                .single();
        String stopListBody = "{\"items\":[{\"id\":" + item + ",\"type\":\"MENU_ITEM\",\"is_available\":false}]}";
        mvc.perform(bearer(
                        post("/api/v1/business/places/{id}/stop-list", own)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(stopListBody),
                        cook))
                .andExpect(status().isOk());
        expectError(
                bearer(
                        post("/api/v1/business/places/{id}/stop-list", foreign)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(stopListBody),
                        cook),
                403);
        expectError(bearer(get("/api/v1/kitchen/orders").param("place_id", foreign.toString()), cook), 403);
        expectError(bearer(post("/api/v1/business/places/{id}/pause", own), cook), 403);
        try {
            mvc.perform(bearer(
                            post("/api/v1/business/places/{id}/pause", own)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{}"),
                            manager))
                    .andExpect(status().isOk());
        } finally {
            mvc.perform(bearer(post("/api/v1/business/places/{id}/resume", own), manager))
                    .andExpect(status().isOk());
        }
        expectError(bearer(get("/api/v1/business/places/{id}/menu", foreign), manager), 403);
        long foreignOrder = jdbc.sql("SELECT id FROM orders WHERE place_id = :place")
                .param("place", foreign)
                .query(Long.class)
                .single();
        expectError(
                bearer(
                        patch("/api/v1/kitchen/orders/{id}/status", foreignOrder)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"status\":\"COOKING\"}"),
                        cook),
                403);
        expectError(
                bearer(
                        patch("/api/v1/kitchen/orders/{id}/status", Long.MAX_VALUE)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"status\":\"COOKING\"}"),
                        cook),
                404);
    }

    @Test
    void managedMenuRequiresManagerOfOwnPlace() throws Exception {
        Long own = placeId(DEV_PLACE);
        var path = "/api/v1/business/places/{id}/menu";
        String manager = login("dev_vuz_manager", DEV_PASSWORD);
        String cook = login(DEV_COOK, DEV_PASSWORD);
        String customer = registerCustomerAndLogin();
        mvc.perform(bearer(get(path, own), manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].place_id").value(own));
        expectError(get(path, own), 401);
        expectError(bearer(get(path, own), "broken"), 401);
        expectError(bearer(get(path, own), cook), 403);
        expectError(bearer(get(path, own), customer), 403);
    }

    @Test
    void businessReadRoutesRequireEmployeeAuthentication() throws Exception {
        Long own = placeId(DEV_PLACE);
        long order = jdbc.sql("SELECT id FROM orders WHERE place_id = :place")
                .param("place", own)
                .query(Long.class)
                .single();
        String customer = registerCustomerAndLogin();
        for (String path :
                List.of("/api/v1/business/places/" + own + "/stop-list", "/api/v1/kitchen/orders/" + order)) {
            expectError(get(path), 401);
            expectError(bearer(get(path), "broken"), 401);
            expectError(bearer(get(path), customer), 403);
        }
    }

    @Test
    void methodSecurityDistinguishesAnonymousAndForbiddenRequests() throws Exception {
        String place = placeId(DEV_PLACE).toString();
        // URL публичный: отказ здесь должен дать именно @PreAuthorize сервиса.
        expectError(get("/api/v1/business/places").param("managerOnly", place).accept(MediaType.APPLICATION_XML), 401)
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        expectError(
                        bearer(
                                get("/api/v1/business/places").param("managerOnly", place),
                                login(DEV_COOK, DEV_PASSWORD)),
                        403)
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
        mvc.perform(bearer(
                        get("/api/v1/business/places").param("managerOnly", place),
                        login("dev_vuz_manager", DEV_PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void customerConverterKeepsCustomerAndEmployeeIdentitiesSeparate() throws Exception {
        String customer = registerCustomerAndLogin();
        Number userIdClaim = requireNonNull(decoder.decode(customer).getClaim("user_id"));
        long userId = userIdClaim.longValue();
        long placeId = placeId(DEV_PLACE);
        long cartId = jdbc.sql("INSERT INTO carts (user_id, place_id) VALUES (:user, :place) RETURNING id")
                .param("user", userId)
                .param("place", placeId)
                .query(Long.class)
                .single();
        mvc.perform(bearer(get(CART_PATH), customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cart_id").value(cartId))
                .andExpect(jsonPath("$.place_id").value(placeId))
                .andExpect(jsonPath("$.items").isEmpty());
        expectError(bearer(kitchenRequest(), customer), 403);
        expectError(bearer(get(CART_PATH), login(DEV_COOK, DEV_PASSWORD)), 403);
        String confused =
                tokens.issue("customer", Map.of("employee_id", userId, "name", "Клиент", "role", "ROLE_CUSTOMER"));
        expectError(bearer(get(CART_PATH), confused), 401);
    }

    @Test
    void managedMenuRoutesRequireManagerAndUnknownRoutesAreClosed() throws Exception {
        String manager = login("dev_vuz_manager", DEV_PASSWORD);
        String cook = login(DEV_COOK, DEV_PASSWORD);
        String customer = registerCustomerAndLogin();
        long own = placeId(DEV_PLACE);
        long item = jdbc.sql("SELECT min(id) FROM menu_items WHERE place_id = :place")
                .param("place", own)
                .query(Long.class)
                .single();
        long modifier = jdbc.sql("SELECT min(id) FROM modifiers WHERE menu_item_id = :item")
                .param("item", item)
                .query(Long.class)
                .single();
        String menuPath = "/api/v1/business/places/" + own + "/menu";
        String modifiersPath = menuPath + "/" + item + "/modifiers";
        record Route(HttpMethod method, String path, String body, int success) {}
        var managerRoutes = List.of(
                new Route(
                        HttpMethod.POST,
                        menuPath,
                        "{\"name\":\"Блюдо\",\"base_price\":10,\"category\":\"SNACKS\",\"cooking_time\":1}",
                        201),
                new Route(HttpMethod.PATCH, menuPath + "/" + item, "{\"name\":\"Новое имя\"}", 200),
                new Route(HttpMethod.POST, modifiersPath, "{\"name\":\"Соус\",\"price\":10,\"type\":\"ADDON\"}", 201),
                new Route(HttpMethod.PATCH, modifiersPath + "/" + modifier, "{\"name\":\"Другой соус\"}", 200),
                new Route(HttpMethod.DELETE, modifiersPath + "/" + modifier, "", 204));
        for (var route : managerRoutes) {
            expectError(
                    request(route.method(), route.path())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(route.body()),
                    401);
            for (String denied : List.of(cook, customer)) {
                expectError(
                        bearer(
                                request(route.method(), route.path())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(route.body()),
                                denied),
                        403);
            }
            mvc.perform(bearer(
                            request(route.method(), route.path())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(route.body()),
                            manager))
                    .andExpect(status().is(route.success()));
        }
        expectError(bearer(post("/api/v1/business/places"), manager), 403);
        expectError(bearer(get("/api/v1/not-in-contract"), manager), 403);
    }

    @Test
    void cartRoutesRequireCustomerAndUseRealResponses() throws Exception {
        String manager = login("dev_vuz_manager", DEV_PASSWORD);
        String cook = login(DEV_COOK, DEV_PASSWORD);
        String customer = registerCustomerAndLogin();
        long dish = jdbc.sql("SELECT id FROM menu_items WHERE place_id = :place AND is_available AND NOT is_archived")
                .param("place", placeId(DEV_PLACE))
                .query(Long.class)
                .single();
        String addBody = "{\"menu_item_id\":" + dish + ",\"quantity\":1,\"selected_modifiers\":[]}";
        String created = mvc.perform(bearer(
                        post("/api/v1/cart/items")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(addBody),
                        customer))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.items[0].quantity").value(1))
                .andReturn()
                .getResponse()
                .getContentAsString();
        long itemId = json.readTree(created).get("items").get(0).get("item_id").asLong();
        String itemPath = "/api/v1/cart/items/" + itemId;
        record Route(HttpMethod method, String path, String body) {}
        for (var route : List.of(
                new Route(HttpMethod.GET, CART_PATH, ""),
                new Route(HttpMethod.POST, "/api/v1/cart/items", addBody),
                new Route(HttpMethod.PATCH, itemPath, "{\"quantity\":2}"),
                new Route(HttpMethod.DELETE, itemPath, ""),
                new Route(HttpMethod.DELETE, CART_PATH, ""))) {
            expectError(
                    request(route.method(), route.path())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(route.body()),
                    401);
            for (String denied : List.of(manager, cook)) {
                expectError(
                        bearer(
                                request(route.method(), route.path())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(route.body()),
                                denied),
                        403);
            }
        }
        mvc.perform(bearer(get(CART_PATH), customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].item_id").value(itemId))
                .andExpect(jsonPath("$.items[0].quantity").value(1));
        mvc.perform(bearer(
                        patch(itemPath).contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":2}"), customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].quantity").value(2));
        mvc.perform(bearer(request(HttpMethod.DELETE, itemPath), customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(bearer(
                        post("/api/v1/cart/items")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(addBody),
                        customer))
                .andExpect(status().isCreated());
        mvc.perform(bearer(request(HttpMethod.DELETE, CART_PATH), customer)).andExpect(status().isNoContent());
        mvc.perform(bearer(get(CART_PATH), customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void orderRoutesRequireCustomerAndUseRealResponses() throws Exception {
        String manager = login("dev_vuz_manager", DEV_PASSWORD);
        String cook = login(DEV_COOK, DEV_PASSWORD);
        String customer = registerCustomerAndLogin();
        long foreignOrder =
                jdbc.sql("SELECT min(id) FROM orders").query(Long.class).single();
        String foreignOrderPath = "/api/v1/orders/" + foreignOrder;
        String orderBody = "{\"order_type\":\"PICKUP\"}";
        record Route(HttpMethod method, String path, String body) {}
        for (var route : List.of(
                new Route(HttpMethod.POST, "/api/v1/orders", orderBody),
                new Route(HttpMethod.GET, "/api/v1/orders/active", ""),
                new Route(HttpMethod.GET, "/api/v1/orders/completed", ""),
                new Route(HttpMethod.GET, "/api/v1/orders/latest", ""),
                new Route(HttpMethod.POST, foreignOrderPath + "/review", "{\"rating\":5}"),
                new Route(HttpMethod.GET, foreignOrderPath, ""))) {
            expectError(
                    request(route.method(), route.path())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(route.body()),
                    401);
            expectError(
                    bearer(
                            request(route.method(), route.path())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(route.body()),
                            "broken"),
                    401);
            for (String denied : List.of(manager, cook)) {
                expectError(
                        bearer(
                                request(route.method(), route.path())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(route.body()),
                                denied),
                        403);
            }
        }
        expectError(
                bearer(
                        post("/api/v1/orders")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(orderBody),
                        customer),
                400,
                "CART_EMPTY");
        mvc.perform(bearer(get("/api/v1/orders/active"), customer))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$").isEmpty());
        mvc.perform(bearer(get("/api/v1/orders/latest"), customer))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        expectError(bearer(get(foreignOrderPath), customer), 404);
        expectError(bearer(get("/api/v1/orders/{id}", Long.MAX_VALUE), customer), 404);

        long dish = jdbc.sql("SELECT id FROM menu_items WHERE place_id = :place AND is_available AND NOT is_archived")
                .param("place", placeId(DEV_PLACE))
                .query(Long.class)
                .single();
        mvc.perform(bearer(
                        post("/api/v1/cart/items")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"menu_item_id\":" + dish + ",\"quantity\":1,\"selected_modifiers\":[]}"),
                        customer))
                .andExpect(status().isCreated());
        String created = mvc.perform(bearer(
                        post("/api/v1/orders")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(orderBody),
                        customer))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.items[0].menu_item_id").value(dish))
                .andReturn()
                .getResponse()
                .getContentAsString();
        long orderId = json.readTree(created).get("order_id").asLong();
        mvc.perform(bearer(get("/api/v1/orders/{id}", orderId), customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order_id").value(orderId));
        mvc.perform(bearer(get("/api/v1/orders/active"), customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].order_id").value(orderId));
        mvc.perform(bearer(get("/api/v1/orders/latest"), customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order_id").value(orderId));
        mvc.perform(bearer(get(CART_PATH), customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void devCustomerCanLoginWithSeededArgon2idPassword() throws Exception {
        String token = customerLogin("+79000000001", DEV_PASSWORD);
        long userId = jdbc.sql("SELECT id FROM users WHERE phone = '+79000000001'")
                .query(Long.class)
                .single();
        assertThat(((Number) decoder.decode(token).getClaim("user_id")).longValue())
                .isEqualTo(userId);
        expectError(customerLoginRequest("+79999999999", DEV_PASSWORD), 401);
        verify(passwords, times(2)).matches(eq(DEV_PASSWORD), startsWith("$argon2id$v=19$m=12288,t=3,p=1$"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"я", "🙂"})
    void customerPasswordsUseArgon2idAndPreserveLongUnicode(String character) throws Exception {
        String password = character.repeat(64);
        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(
                                Map.of("name", "Клиент", "phone", "+79000000003", "password", password))))
                .andExpect(status().isCreated());
        assertThat(jdbc.sql("SELECT password_hash FROM users WHERE phone = '+79000000003'")
                        .query(String.class)
                        .single())
                .startsWith("$argon2id$v=19$m=12288,t=3,p=1$");
        customerLogin("+79000000003", password);
        expectError(customerLoginRequest("+79000000003", character.repeat(63) + "x"), 401);
        expectError(customerLoginRequest("+79000000003", password + character), 401);
        expectError(
                post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(
                                Map.of("name", "Клиент", "phone", "+79000000004", "password", password + character))),
                400);
        verify(passwords, times(1)).encode(password);
        verify(passwords, times(1)).encode(any());
        verify(passwords, times(2)).matches(any(), any());
    }

    private String registerCustomerAndLogin() throws Exception {
        String registration = mvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"name\":\"Новый клиент\",\"phone\":\"+79000000002\",\"password\":\"customer-pass\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.phone").value("+79000000002"))
                .andExpect(jsonPath("$.created_at").value(NOW.toString()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        long registeredId = json.readTree(registration).get("user_id").asLong();
        String token = customerLogin("+79000000002", "customer-pass");
        Jwt jwt = decoder.decode(token);
        assertThat(((Number) jwt.getClaim("user_id")).longValue()).isEqualTo(registeredId);
        assertThat(jwt.getClaimAsString("role")).isEqualTo("ROLE_CUSTOMER");
        return token;
    }

    private String customerLogin(String phone, String password) throws Exception {
        String body = mvc.perform(customerLoginRequest(phone, password))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token_type").value("Bearer"))
                .andExpect(jsonPath("$.expires_in").value(900))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return json.readTree(body).get("access_token").asString();
    }

    private MockHttpServletRequestBuilder customerLoginRequest(String phone, String password) {
        return post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("phone", phone, "password", password)));
    }

    private String login(String username, String password) throws Exception {
        var result = mvc.perform(loginRequest(username, password))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token_type").value("Bearer"))
                .andExpect(jsonPath("$.expires_in").value(900))
                .andReturn();
        var body = json.readTree(result.getResponse().getContentAsString());
        assertThat(body.size()).isEqualTo(3);
        return body.get("access_token").asString();
    }

    private MockHttpServletRequestBuilder loginRequest(String username, String password) {
        return post(LOGIN_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", username, "password", password)));
    }

    private MockHttpServletRequestBuilder kitchenRequest() {
        return get("/api/v1/kitchen/orders")
                .param("place_id", placeId(DEV_PLACE).toString());
    }

    private Long placeId(String prefix) {
        return employees.findByUsername(prefix + "_cook").orElseThrow().getPlaceId();
    }

    private MockHttpServletRequestBuilder bearer(MockHttpServletRequestBuilder request, String token) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private ResultActions expectError(MockHttpServletRequestBuilder request, int status) throws Exception {
        String code = switch (status) {
            case 400 -> "VALIDATION_ERROR";
            case 401 -> "AUTHENTICATION_FAILED";
            case 403 -> "ACCESS_DENIED";
            case 404 -> "RESOURCE_NOT_FOUND";
            default -> throw new IllegalArgumentException();
        };
        return expectError(request, status, code);
    }

    private ResultActions expectError(MockHttpServletRequestBuilder request, int status, String code) throws Exception {
        return mvc.perform(request)
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").value(NOW.toString()))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.path").isString())
                .andExpect(jsonPath("$.error").isString())
                .andExpect(jsonPath("$.message").isString());
    }

    // Отдельный параметр публичного маршрута позволяет проверить именно @PreAuthorize.
    @RestController
    @RequiredArgsConstructor
    static class ProbeController {
        private final ProtectedScenarios scenarios;

        @GetMapping(value = "/api/v1/business/places", params = "managerOnly")
        Map<String, Object> methodSecurity(@RequestParam long managerOnly) {
            scenarios.manager(managerOnly);
            return Map.of();
        }
    }

    @RequiredArgsConstructor
    static class ProtectedScenarios {
        private final PlaceAccessGuard guard;

        @PreAuthorize("hasRole('MANAGER')")
        public void manager(long placeId) {
            guard.checkAccess(placeId);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SecurityFixtureConfiguration {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }
}
