package shawarma.common.error;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import shawarma.common.config.TimeConfiguration;
import shawarma.shared.order.OrderStatus;

@WebMvcTest(controllers = {ApiErrorController.class, ApiExceptionHandlerTest.ProbeController.class})
@AutoConfigureMockMvc(addFilters = false)
@Import({
    ApiExceptionHandler.class,
    ErrorResponseFactory.class,
    TimeConfiguration.class,
    ApiExceptionHandlerTest.ProbeController.class,
    ApiExceptionHandlerTest.FixedTimeConfiguration.class
})
class ApiExceptionHandlerTest {

    private static final String PRIVATE_DETAILS = "private details";

    private static final String DATABASE_BUG_KIND = "database";

    private static final Instant NOW = Instant.parse("2026-11-07T12:34:56Z");

    @Autowired
    private MockMvc mvc;

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void invalidInputUsesValidationError(MockHttpServletRequestBuilder request, String path) throws Exception {
        assertError(request, 400, ErrorCode.VALIDATION_ERROR, path);
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of(
                        post("/probe/body")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{"),
                        "/probe/body"),
                Arguments.of(
                        post("/probe/body")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"quantity\":1,\"status\":\"UNKNOWN\"}"),
                        "/probe/body"),
                Arguments.of(
                        post("/probe/body")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"quantity\":0}"),
                        "/probe/body"),
                Arguments.of(get("/probe/quantity").param("quantity", "abc"), "/probe/quantity"),
                Arguments.of(get("/probe/quantity").param("quantity", "0"), "/probe/quantity"));
    }

    @ParameterizedTest
    @CsvSource({
        "CART_EMPTY, 400",
        "ORDER_TEMPORARILY_RESTRICTED, 409",
        "ACTIVE_ORDER_LIMIT_EXCEEDED, 409",
        "ORDER_COOLDOWN_ACTIVE, 409",
        "ORDER_QUANTITY_LIMIT_EXCEEDED, 409",
        "ORDER_VALUE_LIMIT_EXCEEDED, 409",
        "PLACE_PAUSE_NOT_ALLOWED, 409",
        "EMPLOYEE_USERNAME_ALREADY_REGISTERED, 409",
        "EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED, 409"
    })
    void scenarioKeepsItsCodeAndMessage(ErrorCode code, int httpStatus) throws Exception {
        String path = "/probe/scenario/" + code;
        assertError(get(path), httpStatus, code, path)
                .andExpect(jsonPath("$.message").value("Операция недоступна"));
    }

    @ParameterizedTest
    @MethodSource("httpErrors")
    void frameworkKeepsItsHttpStatus(MockHttpServletRequestBuilder request, int httpStatus, ErrorCode code, String path)
            throws Exception {
        assertError(request, httpStatus, code, path);
    }

    @Test
    void methodNotAllowedKeepsItsAllowHeader() throws Exception {
        assertError(put("/probe/json"), 405, ErrorCode.REQUEST_ERROR, "/probe/json")
                .andExpect(header().string(HttpHeaders.ALLOW, containsString("GET")));
    }

    static Stream<Arguments> httpErrors() {
        return Stream.of(
                Arguments.of(get("/missing"), 404, ErrorCode.RESOURCE_NOT_FOUND, "/missing"),
                Arguments.of(
                        get("/probe/json").accept(MediaType.APPLICATION_XML),
                        406,
                        ErrorCode.REQUEST_ERROR,
                        "/probe/json"),
                Arguments.of(
                        post("/probe/body").contentType(MediaType.TEXT_PLAIN).content("text"),
                        415,
                        ErrorCode.REQUEST_ERROR,
                        "/probe/body"),
                Arguments.of(get("/probe/unavailable"), 503, ErrorCode.INTERNAL_ERROR, "/probe/unavailable"));
    }

    @ParameterizedTest
    @MethodSource("unauthorizedRequests")
    void unauthorizedResponsesIncludeBearerChallenge(MockHttpServletRequestBuilder request, String path)
            throws Exception {
        assertError(request, 401, ErrorCode.AUTHENTICATION_FAILED, path)
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
    }

    static Stream<Arguments> unauthorizedRequests() {
        return Stream.of(
                Arguments.of(get("/probe/scenario/AUTHENTICATION_FAILED"), "/probe/scenario/AUTHENTICATION_FAILED"),
                Arguments.of(
                        get("/error")
                                .with(request -> {
                                    request.setDispatcherType(DispatcherType.ERROR);
                                    return request;
                                })
                                .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 401)
                                .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/original"),
                        "/original"));
    }

    @Test
    void badCredentialsUseLoginMessageAndKeepBearerChallenge() throws Exception {
        String path = "/probe/bad-credentials";
        assertError(get(path), 401, ErrorCode.AUTHENTICATION_FAILED, path)
                .andExpect(jsonPath("$.message").value("Неверный логин или пароль"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/probe/authentication-required", "/probe/unauthorized"})
    void otherUnauthorizedErrorsKeepAuthenticationRequiredMessage(String path) throws Exception {
        assertError(get(path), 401, ErrorCode.AUTHENTICATION_FAILED, path)
                .andExpect(jsonPath("$.message").value("Необходима аутентификация"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/probe/bug/argument", "/probe/bug/" + DATABASE_BUG_KIND, "/probe/invalid-return"})
    void programmingErrorsRemainInternal(String path) throws Exception {
        assertError(get(path), 500, ErrorCode.INTERNAL_ERROR, path)
                .andExpect(jsonPath("$.message").value("Внутренняя ошибка сервера"));
    }

    @Test
    void errorDispatchUsesOriginalPathAndHidesDetails() throws Exception {
        assertError(
                        get("/error")
                                .with(request -> {
                                    request.setDispatcherType(DispatcherType.ERROR);
                                    return request;
                                })
                                .accept(MediaType.TEXT_HTML)
                                .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
                                .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/original")
                                .requestAttr(RequestDispatcher.ERROR_MESSAGE, PRIVATE_DETAILS)
                                .requestAttr(
                                        RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException(PRIVATE_DETAILS)),
                        500,
                        ErrorCode.INTERNAL_ERROR,
                        "/original")
                .andExpect(jsonPath("$.message").value("Внутренняя ошибка сервера"));
    }

    private ResultActions assertError(
            MockHttpServletRequestBuilder request, int httpStatus, ErrorCode code, String path) throws Exception {
        return mvc.perform(request)
                .andExpect(status().is(httpStatus))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.*", hasSize(6)))
                .andExpect(jsonPath("$.timestamp").value(NOW.toString()))
                .andExpect(jsonPath("$.status").value(httpStatus))
                .andExpect(
                        jsonPath("$.error").value(HttpStatus.valueOf(httpStatus).getReasonPhrase()))
                .andExpect(jsonPath("$.code").value(code.name()))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(containsString(PRIVATE_DETAILS))))
                .andExpect(jsonPath("$.path").value(path));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedTimeConfiguration {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @RestController
    @RequestMapping("/probe")
    static class ProbeController {
        @PostMapping(path = "/body", consumes = MediaType.APPLICATION_JSON_VALUE)
        Input body(@Valid @RequestBody Input input) {
            return input;
        }

        @GetMapping("/quantity")
        int quantity(@RequestParam @Min(1) int quantity) {
            return quantity;
        }

        @GetMapping(path = "/json", produces = MediaType.APPLICATION_JSON_VALUE)
        Input json() {
            return new Input(1, OrderStatus.ACCEPTED);
        }

        @GetMapping("/scenario/{code}")
        void scenario(@PathVariable ErrorCode code) {
            throw new ApiException(code, "Операция недоступна");
        }

        @GetMapping("/bug/{kind}")
        void bug(@PathVariable String kind) {
            if (DATABASE_BUG_KIND.equals(kind)) {
                throw new DataIntegrityViolationException(PRIVATE_DETAILS);
            }
            throw new IllegalArgumentException(PRIVATE_DETAILS);
        }

        @GetMapping("/invalid-return")
        @Min(1)
        int invalidReturn() {
            return 0;
        }

        @GetMapping("/unavailable")
        void unavailable() {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, PRIVATE_DETAILS);
        }

        @GetMapping("/unauthorized")
        void unauthorized() {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, PRIVATE_DETAILS);
        }

        @GetMapping("/bad-credentials")
        void badCredentials() {
            throw new BadCredentialsException(PRIVATE_DETAILS);
        }

        @GetMapping("/authentication-required")
        void authenticationRequired() {
            throw new AuthenticationCredentialsNotFoundException(PRIVATE_DETAILS);
        }
    }

    record Input(@Min(1) int quantity, @NotNull OrderStatus status) {}
}
