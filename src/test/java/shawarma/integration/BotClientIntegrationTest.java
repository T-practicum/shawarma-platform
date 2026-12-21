package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
        properties = {
            "INTEGRATION_IDENTITY_ISSUER=test-gateway",
            "INTEGRATION_IDENTITY_TOKEN=test-identity-token",
            "INTEGRATION_ORDER_EVENTS_TOKEN=test-events-token"
        })
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import(PostgresTestConfiguration.class)
@Transactional
class BotClientIntegrationTest {

    private static final String AUTH = "/internal/v1/external-auth";
    private static final String TECHNICAL_TOKEN = "X-Integration-Token";
    private static final String IDENTITY_TOKEN = "test-identity-token";
    private static final String FIRST_IDENTITY = "{\"subject\":\"telegram:42\"}";
    private static final String SECOND_IDENTITY = "{\"subject\":\"max:42\"}";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JwtDecoder decoder;

    @Test
    void externallyRegisteredCustomerCanRefreshAndLinkAnotherIdentity() throws Exception {
        mvc.perform(identity("/session", FIRST_IDENTITY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EXTERNAL_IDENTITY_NOT_LINKED"));

        var registered = mvc.perform(identity("/register", FIRST_IDENTITY))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn()
                .getResponse();
        String bearer = accessToken(registered.getContentAsString());
        long userId = Long.parseLong(decoder.decode(bearer).getSubject());
        assertThat(jdbc.queryForObject("SELECT phone FROM users WHERE id = ?", String.class, userId))
                .isNull();
        mvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user_id").value(userId));

        var cookie = requireNonNull(registered.getCookies()[0]);
        mvc.perform(identity("/link", SECOND_IDENTITY)).andExpect(status().isUnauthorized());
        mvc.perform(identity("/link", SECOND_IDENTITY).header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer))
                .andExpect(status().isNoContent());
        mvc.perform(identity("/link", SECOND_IDENTITY).header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer))
                .andExpect(status().isNoContent());
        var session = mvc.perform(identity("/session", SECOND_IDENTITY))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        assertThat(decoder.decode(accessToken(session.getContentAsString())).getSubject())
                .isEqualTo(Long.toString(userId));

        var refreshed = mvc.perform(post("/api/v1/auth/refresh")
                        .header("X-Auth-Request", "1")
                        .cookie(cookie))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        assertThat(decoder.decode(accessToken(refreshed.getContentAsString())).getSubject())
                .isEqualTo(Long.toString(userId));
    }

    @Test
    void sameProviderIdInDifferentNamespacesBelongsToDifferentCustomers() throws Exception {
        String telegram = register(FIRST_IDENTITY);
        String max = register(SECOND_IDENTITY);
        String telegramCustomer = decoder.decode(telegram).getSubject();
        String maxCustomer = decoder.decode(max).getSubject();
        assertThat(telegramCustomer).isNotEqualTo(maxCustomer);
        assertThat(decoder.decode(openSession(FIRST_IDENTITY)).getSubject()).isEqualTo(telegramCustomer);
        assertThat(decoder.decode(openSession(SECOND_IDENTITY)).getSubject()).isEqualTo(maxCustomer);
    }

    @Test
    void linkingAnOccupiedIdentityKeepsTheOriginalOwner() throws Exception {
        String owner = register(FIRST_IDENTITY);
        String other = register(SECOND_IDENTITY);

        mvc.perform(identity("/link", FIRST_IDENTITY).header(HttpHeaders.AUTHORIZATION, "Bearer " + other))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXTERNAL_IDENTITY_CONFLICT"));

        assertThat(decoder.decode(openSession(FIRST_IDENTITY)).getSubject())
                .isEqualTo(decoder.decode(owner).getSubject());
    }

    private String register(String identity) throws Exception {
        return accessToken(mvc.perform(identity("/register", identity))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }

    private String openSession(String identity) throws Exception {
        return accessToken(mvc.perform(identity("/session", identity))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }

    @Test
    void channelHasOneOwnerAndLookupRequiresIdentityCredential() throws Exception {
        String bearer = register(FIRST_IDENTITY);
        mvc.perform(identity("/link", "{\"subject\":\"telegram:43\"}")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer))
                .andExpect(status().isConflict());
        mvc.perform(identity("/owner", FIRST_IDENTITY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user_id")
                        .value(Long.parseLong(decoder.decode(bearer).getSubject())))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        mvc.perform(post(AUTH + "/owner")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TECHNICAL_TOKEN, "test-events-token")
                        .content(FIRST_IDENTITY))
                .andExpect(status().isForbidden());
    }

    @Test
    void statusLookupRequiresEventCredentialAndAnOrderOwner() throws Exception {
        String path = "/internal/v1/order-statuses";
        String request = "{\"orders\":[{\"order_id\":1,\"user_id\":9223372036854775807}]}";
        mvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TECHNICAL_TOKEN, IDENTITY_TOKEN)
                        .content(request))
                .andExpect(status().isForbidden());
        mvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TECHNICAL_TOKEN, "test-events-token")
                        .content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        mvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TECHNICAL_TOKEN, "test-events-token")
                        .content("{\"orders\":[null]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void technicalPermissionsAreIndependent() throws Exception {
        mvc.perform(get("/internal/v1/order-events")).andExpect(status().isUnauthorized());
        mvc.perform(get("/internal/v1/order-events").header(TECHNICAL_TOKEN, IDENTITY_TOKEN))
                .andExpect(status().isForbidden());
        mvc.perform(post(AUTH + "/session")
                        .header(TECHNICAL_TOKEN, "test-events-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(FIRST_IDENTITY))
                .andExpect(status().isForbidden());
        mvc.perform(get("/internal/v1/order-events").header(TECHNICAL_TOKEN, "test-events-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.has_more").value(false));
    }

    private static MockHttpServletRequestBuilder identity(String path, String body) {
        return post(AUTH + path)
                .header(TECHNICAL_TOKEN, IDENTITY_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private String accessToken(String body) {
        return json.readTree(body).get("access_token").asString();
    }
}
