
package shawarma.customer.order.application;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import(PostgresTestConfiguration.class)
@Transactional
class OrderQueryIntegrationTest {

    private static final String ORDERS = "/api/v1/orders";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private OrderQueryService service;

    private record Customer(long id, String token) {}

    private Customer createCustomer(String phone) throws Exception {
        String registration = mvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(Map.of(
                                        "name", "Тестовый клиент",
                                        "phone", phone,
                                        "password", "customer-pass"
                                )))
                )
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        long userId = json.readTree(registration)
                .get("user_id").asLong();

        String login = mvc.perform(
                        post("/api/v1/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(Map.of(
                                        "phone", phone,
                                        "password", "customer-pass"
                                )))
                )
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String token = json.readTree(login)
                .get("access_token").asString();

        return new Customer(userId, token);
    }

    private long getPlaceId() {
        return jdbc.sql("SELECT MIN(id) FROM places")
                .query(Long.class)
                .single();
    }

    private long createOrder(
            long userId,
            String orderStatus,
            String createdAt
    ) {
        return jdbc.sql("""
                INSERT INTO orders (
                    user_id,
                    customer_name,
                    place_id,
                    total_amount,
                    status,
                    order_type,
                    created_at
                )
                VALUES (
                    :userId,
                    'Тестовый клиент',
                    :placeId,
                    250.00,
                    :status,
                    'PICKUP',
                    CAST(:createdAt AS TIMESTAMPTZ)
                )
                RETURNING id
                """)
                .param("userId", userId)
                .param("placeId", getPlaceId())
                .param("status", orderStatus)
                .param("createdAt", createdAt)
                .query(Long.class)
                .single();
    }

    private ResultActions getAsCustomer(
            String path,
            Customer customer
    ) throws Exception {
        return mvc.perform(
                get(path).header(
                        HttpHeaders.AUTHORIZATION,
                        "Bearer " + customer.token()
                )
        );
    }

    @Test
    void activeOrdersContainOnlyActiveStatuses() throws Exception {
        Customer customer = createCustomer("+79000000111");

        long accepted = createOrder(
                customer.id(), "ACCEPTED",
                "2026-11-01T10:00:00Z"
        );

        long cooking = createOrder(
                customer.id(), "COOKING",
                "2026-11-01T11:00:00Z"
        );

        long ready = createOrder(
                customer.id(), "READY",
                "2026-11-01T12:00:00Z"
        );

        createOrder(
                customer.id(), "COMPLETED",
                "2026-11-01T13:00:00Z"
        );

        getAsCustomer(ORDERS + "/active", customer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].order_id").value(ready))
                .andExpect(jsonPath("$[0].status").value("READY"))
                .andExpect(jsonPath("$[1].order_id").value(cooking))
                .andExpect(jsonPath("$[1].status").value("COOKING"))
                .andExpect(jsonPath("$[2].order_id").value(accepted))
                .andExpect(jsonPath("$[2].status").value("ACCEPTED"));
    }

    @Test
    void latestReturnsNewestOrderRegardlessOfStatus()
            throws Exception {

        Customer customer = createCustomer("+79000000112");

        createOrder(
                customer.id(), "ACCEPTED",
                "2026-11-01T10:00:00Z"
        );

        long latest = createOrder(
                customer.id(), "COMPLETED",
                "2026-11-01T12:00:00Z"
        );

        getAsCustomer(ORDERS + "/latest", customer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order_id").value(latest))
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    void latestReturns204WhenCustomerHasNoOrders()
            throws Exception {

        Customer customer = createCustomer("+79000000113");

        getAsCustomer(ORDERS + "/latest", customer)
                .andExpect(status().isNoContent());
    }

    @Test
    void customerCannotReadAnotherCustomersOrder()
            throws Exception {

        Customer owner = createCustomer("+79000000114");
        Customer other = createCustomer("+79000000115");

        long orderId = createOrder(
                owner.id(), "ACCEPTED",
                "2026-11-01T10:00:00Z"
        );

        getAsCustomer(ORDERS + "/" + orderId, owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order_id").value(orderId));

        getAsCustomer(ORDERS + "/" + orderId, other)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code")
                        .value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void orderStatusIsUpdatedFromDatabase()
            throws Exception {

        Customer customer = createCustomer("+79000000116");

        long orderId = createOrder(
                customer.id(), "ACCEPTED",
                "2026-11-01T10:00:00Z"
        );

        getAsCustomer(ORDERS + "/" + orderId, customer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        int updated = jdbc.sql("""
                UPDATE orders
                SET status = 'COOKING',
                    cooking_started_at = CURRENT_TIMESTAMP
                WHERE id = :orderId
                """)
                .param("orderId", orderId)
                .update();

        assertThat(updated).isEqualTo(1);

        entityManager.clear();

        getAsCustomer(ORDERS + "/" + orderId, customer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COOKING"));

        getAsCustomer(ORDERS + "/active", customer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("COOKING"));
    }

    @Test
    void ordersRequireAuthentication() throws Exception {
        mvc.perform(get(ORDERS + "/active"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get(ORDERS + "/latest"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get(ORDERS + "/1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void directServiceCallsRequireAuthentication() {
        SecurityContextHolder.clearContext();
        try {
            assertThatThrownBy(() -> service.getActiveOrders(1L))
                    .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
            assertThatThrownBy(() -> service.getLatestOrder(1L))
                    .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
            assertThatThrownBy(() -> service.getOrderById(1L, 1L))
                    .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void directServiceCallsRequireCustomerRole() {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        "manager", null, List.of(new SimpleGrantedAuthority("ROLE_MANAGER"))
                )
        );
        try {
            assertThatThrownBy(() -> service.getActiveOrders(1L))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> service.getLatestOrder(1L))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> service.getOrderById(1L, 1L))
                    .isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void activeOrdersDoNotContainOtherCustomersOrders()
            throws Exception {

        Customer first = createCustomer("+79000000117");
        Customer second = createCustomer("+79000000118");

        long ownOrder = createOrder(
                first.id(), "ACCEPTED",
                "2026-11-01T10:00:00Z"
        );

        createOrder(
                second.id(), "READY",
                "2026-11-01T11:00:00Z"
        );

        getAsCustomer(ORDERS + "/active", first)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].order_id").value(ownOrder));
    }

    @Test
    void latestDoesNotReturnOtherCustomersOrder()
            throws Exception {

        Customer first = createCustomer("+79000000119");
        Customer second = createCustomer("+79000000120");

        long ownOrder = createOrder(
                first.id(), "ACCEPTED",
                "2026-11-01T10:00:00Z"
        );

        createOrder(
                second.id(), "COMPLETED",
                "2026-11-01T12:00:00Z"
        );

        getAsCustomer(ORDERS + "/latest", first)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order_id").value(ownOrder));
    }

    @Test
    void activeOrdersAreSortedByIdWhenCreatedAtIsEqual()
            throws Exception {

        Customer customer = createCustomer("+79000000121");

        long first = createOrder(
                customer.id(), "ACCEPTED",
                "2026-11-01T10:00:00Z"
        );

        long second = createOrder(
                customer.id(), "READY",
                "2026-11-01T10:00:00Z"
        );

        getAsCustomer(ORDERS + "/active", customer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].order_id").value(second))
                .andExpect(jsonPath("$[1].order_id").value(first));
    }
}
