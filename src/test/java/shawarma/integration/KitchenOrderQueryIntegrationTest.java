package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.security.EmployeePrincipal;
import shawarma.business.kitchen.application.KitchenOrderQueryService;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.shared.order.OrderStatus;
import shawarma.support.PostgresTestConfiguration;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import(PostgresTestConfiguration.class)
@Transactional
class KitchenOrderQueryIntegrationTest {

    private static final Instant CREATED = Instant.parse("2026-11-08T07:00:00Z");
    private static final String MODIFIERS = """
			[{"type":"ADDON","name":"Соус","price":0.10},
			 {"type":"EXCLUSION","name":"Без лука","price":0.00}]
			""";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtTokenIssuer tokens;

    @Autowired
    private KitchenOrderQueryService service;

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void returnsSingleOwnOrderInAnyStatusWithStoredSnapshots(OrderStatus initial) throws Exception {
        long own = insertPlace();
        long id = insertOrder(own, initial, CREATED, MODIFIERS);
        if (initial == OrderStatus.CANCELLED) {
            jdbc.update("UPDATE orders SET cancellation_comment = 'Закончился соус' WHERE id = ?", id);
        }
        for (EmployeeRole role : EmployeeRole.values()) {
            var response = mvc.perform(orderRequest(id, own, role))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.order_id").value(id))
                    .andExpect(jsonPath("$.place_id").value(own))
                    .andExpect(jsonPath("$.status").value(initial.name()))
                    .andExpect(jsonPath("$.customer_name").value("Имя из заказа"))
                    .andExpect(jsonPath("$.total_amount").value(500.20))
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].menu_item_id").value(nullValue()))
                    .andExpect(jsonPath("$.items[0].dish_name").value("Снимок шаурмы"))
                    .andExpect(jsonPath("$.items[0].base_price").value(250.00))
                    .andExpect(jsonPath("$.items[0].quantity").value(2))
                    .andExpect(jsonPath("$.items[0].subtotal").value(500.20))
                    .andExpect(jsonPath("$.items[0].modifiers_snapshot[*].name", contains("Соус", "Без лука")))
                    .andExpect(
                            jsonPath("$.items[0].modifiers_snapshot[0].price").value(0.10));
            boolean cancelled = initial == OrderStatus.CANCELLED;
            String cancelledAt = cancelled ? CREATED.plusSeconds(180).toString() : null;
            String reason = cancelled ? "OUT_OF_STOCK" : null;
            String comment = cancelled ? "Закончился соус" : null;
            response.andExpect(jsonPath("$.cancelled_at").value(cancelledAt))
                    .andExpect(jsonPath("$.cancellation_reason").value(reason))
                    .andExpect(jsonPath("$.cancellation_comment").value(comment));
        }
    }

    @Test
    void singleOrderPreservesNullAndEmptyModifierSnapshots() throws Exception {
        long own = insertPlace();
        long withoutModifiers = insertOrder(own, OrderStatus.ACCEPTED, CREATED, null);
        long emptyModifiers = insertOrder(own, OrderStatus.ACCEPTED, CREATED, "[]");
        mvc.perform(orderRequest(withoutModifiers, own, EmployeeRole.COOK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].modifiers_snapshot").hasJsonPath())
                .andExpect(jsonPath("$.items[0].modifiers_snapshot").value(nullValue()));
        mvc.perform(orderRequest(emptyModifiers, own, EmployeeRole.COOK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].modifiers_snapshot").isArray())
                .andExpect(jsonPath("$.items[0].modifiers_snapshot").isEmpty());
    }

    @ParameterizedTest
    @EnumSource(EmployeeRole.class)
    void singleOrderDistinguishesForeignAndMissingOrders(EmployeeRole role) throws Exception {
        long own = insertPlace();
        long foreign = insertOrder(insertPlace(), OrderStatus.COMPLETED, CREATED, null);
        mvc.perform(orderRequest(foreign, own, role))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(orderRequest(Long.MAX_VALUE, own, role))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", "9223372036854775808"})
    void malformedOrderIdReturnsValidationError(String id) throws Exception {
        mvc.perform(get("/api/v1/kitchen/orders/{id}", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + employeeToken(insertPlace(), EmployeeRole.COOK)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @ParameterizedTest
    @EnumSource(
            value = OrderStatus.class,
            names = {"COMPLETED", "CANCELLED"})
    void terminalOrderRemainsReadableAfterLeavingQueue(OrderStatus target) throws Exception {
        long own = insertPlace();
        long id = insertOrder(
                own, target == OrderStatus.COMPLETED ? OrderStatus.READY : OrderStatus.ACCEPTED, CREATED, MODIFIERS);
        mvc.perform(orderRequest(id, own, EmployeeRole.COOK)).andExpect(status().isOk());
        String body = target == OrderStatus.COMPLETED
                ? "{\"status\":\"COMPLETED\"}"
                : "{\"status\":\"CANCELLED\",\"cancellation_reason\":\"OUT_OF_STOCK\",\"cancellation_comment\":\"Нет соуса\"}";
        String updated = mvc.perform(patch("/api/v1/kitchen/orders/{id}/status", id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + employeeToken(own, EmployeeRole.COOK))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(target.name()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        mvc.perform(queueRequest(own, own, EmployeeRole.COOK))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
        mvc.perform(orderRequest(id, own, EmployeeRole.COOK))
                .andExpect(status().isOk())
                .andExpect(content().json(updated, JsonCompareMode.STRICT));
    }

    @Test
    void singleOrderServiceChecksRoleAndPlaceWithoutHttpFilters() {
        long own = insertPlace();
        long foreign = insertOrder(insertPlace(), OrderStatus.ACCEPTED, CREATED, null);
        try {
            SecurityContextHolder.getContext()
                    .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            "customer", null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
            assertThatThrownBy(() -> service.getOrder(foreign)).isInstanceOf(AccessDeniedException.class);
            var employee = new EmployeePrincipal(1L, EmployeeRole.COOK, own, "Повар");
            SecurityContextHolder.getContext()
                    .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            employee, null, List.of(new SimpleGrantedAuthority("ROLE_COOK"))));
            assertThatThrownBy(() -> service.getOrder(foreign)).isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @ParameterizedTest
    @EnumSource(EmployeeRole.class)
    void returnsOwnActiveOrdersOldestFirstWithSnapshotsEvenWhenPlaceIsClosed(EmployeeRole role) throws Exception {
        long own = insertPlace();
        long accepted = insertOrder(own, OrderStatus.ACCEPTED, CREATED, MODIFIERS);
        jdbc.update("""
				INSERT INTO order_items (order_id, menu_item_id, dish_name, base_price, quantity, subtotal, modifiers_snapshot)
				VALUES (?, NULL, 'Морс', 80.00, 1, 80.00, NULL)
				""", accepted);
        jdbc.update("UPDATE orders SET total_amount = 580.20 WHERE id = ?", accepted);
        long laterReady = insertOrder(own, OrderStatus.READY, CREATED.plusSeconds(600), "[]");
        long cooking = insertOrder(own, OrderStatus.COOKING, CREATED.plusSeconds(300), null);
        long earlierReady = insertOrder(own, OrderStatus.READY, CREATED.plusSeconds(300), "[]");
        for (OrderStatus inactive : List.of(OrderStatus.CREATED, OrderStatus.COMPLETED, OrderStatus.CANCELLED)) {
            insertOrder(own, inactive, CREATED.minusSeconds(60), null);
        }
        insertOrder(insertPlace(), OrderStatus.ACCEPTED, CREATED.minusSeconds(120), MODIFIERS);

        mvc.perform(queueRequest(own, own, role))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath(
                        "$[*].order_id", contains((int) accepted, (int) cooking, (int) earlierReady, (int) laterReady)))
                .andExpect(jsonPath("$[*].place_id", contains((int) own, (int) own, (int) own, (int) own)))
                .andExpect(jsonPath("$[*].status", contains("ACCEPTED", "COOKING", "READY", "READY")))
                .andExpect(jsonPath("$[0].created_at").value(CREATED.toString()))
                .andExpect(jsonPath("$[0].order_type").value("PICKUP"))
                .andExpect(jsonPath("$[0].customer_name").value("Имя из заказа"))
                .andExpect(jsonPath("$[0].total_amount").value(580.20))
                .andExpect(jsonPath("$[0].cooking_started_at").hasJsonPath())
                .andExpect(jsonPath("$[0].cooking_started_at").value(nullValue()))
                .andExpect(jsonPath("$[0].ready_at").hasJsonPath())
                .andExpect(jsonPath("$[0].ready_at").value(nullValue()))
                .andExpect(jsonPath("$[0].completed_at").hasJsonPath())
                .andExpect(jsonPath("$[0].completed_at").value(nullValue()))
                .andExpect(jsonPath("$[0].cancelled_at").hasJsonPath())
                .andExpect(jsonPath("$[0].cancelled_at").value(nullValue()))
                .andExpect(jsonPath("$[0].cancellation_reason").hasJsonPath())
                .andExpect(jsonPath("$[0].cancellation_reason").value(nullValue()))
                .andExpect(jsonPath("$[0].cancellation_comment").hasJsonPath())
                .andExpect(jsonPath("$[0].cancellation_comment").value(nullValue()))
                .andExpect(jsonPath("$[0].items.length()").value(2))
                .andExpect(jsonPath("$[0].items[*].dish_name", contains("Снимок шаурмы", "Морс")))
                .andExpect(jsonPath("$[0].items[0].menu_item_id").hasJsonPath())
                .andExpect(jsonPath("$[0].items[0].menu_item_id").value(nullValue()))
                .andExpect(jsonPath("$[0].items[0].base_price").value(250.00))
                .andExpect(jsonPath("$[0].items[0].quantity").value(2))
                .andExpect(jsonPath("$[0].items[0].subtotal").value(500.20))
                .andExpect(jsonPath("$[0].items[0].modifiers_snapshot[*].type", contains("ADDON", "EXCLUSION")))
                .andExpect(jsonPath("$[0].items[0].modifiers_snapshot[*].name", contains("Соус", "Без лука")))
                .andExpect(jsonPath("$[0].items[0].modifiers_snapshot[0].price").isNumber())
                .andExpect(jsonPath("$[0].items[0].modifiers_snapshot[0].price").value(0.10))
                .andExpect(jsonPath("$[0].items[0].modifiers_snapshot[1].price").value(0.00))
                .andExpect(jsonPath("$[1].items.length()").value(1))
                .andExpect(jsonPath("$[1].items[0].modifiers_snapshot").hasJsonPath())
                .andExpect(jsonPath("$[1].items[0].modifiers_snapshot").value(nullValue()))
                .andExpect(jsonPath("$[2].items[0].modifiers_snapshot").isEmpty())
                .andExpect(jsonPath("$[3].items[0].modifiers_snapshot").isEmpty())
                .andExpect(jsonPath("$[1].cooking_started_at")
                        .value(CREATED.plusSeconds(360).toString()))
                .andExpect(
                        jsonPath("$[2].ready_at").value(CREATED.plusSeconds(420).toString()));
    }

    @ParameterizedTest
    @EnumSource(
            value = OrderStatus.class,
            names = {"ACCEPTED", "COOKING", "READY"})
    void filtersByOwnPlaceAndActiveStatusWithStableOldestFirstOrder(OrderStatus selected) throws Exception {
        long own = insertPlace();
        long later = insertOrder(own, selected, CREATED.plusSeconds(60), null);
        long earlier = insertOrder(own, selected, CREATED, null);
        long sameTime = insertOrder(own, selected, CREATED, null);
        insertOrder(insertPlace(), selected, CREATED.minusSeconds(120), null);
        for (OrderStatus other : List.of(OrderStatus.ACCEPTED, OrderStatus.COOKING, OrderStatus.READY)) {
            if (other != selected) {
                insertOrder(own, other, CREATED.minusSeconds(60), null);
            }
        }
        mvc.perform(queueRequest(own, own, EmployeeRole.COOK).param("status", selected.name()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].order_id", contains((int) earlier, (int) sameTime, (int) later)))
                .andExpect(jsonPath("$[*].status", contains(selected.name(), selected.name(), selected.name())));
    }

    @Test
    void emptyQueueReturnsEmptyArrayIncludingWhenOnlyInactiveOrdersExist() throws Exception {
        long own = insertPlace();
        mvc.perform(queueRequest(own, own, EmployeeRole.COOK))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
        insertOrder(own, OrderStatus.COMPLETED, CREATED, null);
        insertOrder(own, OrderStatus.CANCELLED, CREATED, null);
        mvc.perform(queueRequest(own, own, EmployeeRole.COOK))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "UNKNOWN", "CREATED", "COMPLETED", "CANCELLED"})
    void invalidStatusReturnsValidationError(String invalid) throws Exception {
        long own = insertPlace();
        mvc.perform(queueRequest(own, own, EmployeeRole.COOK).param("status", invalid))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void missingOrMalformedPlaceReturnsValidationError() throws Exception {
        long own = insertPlace();
        String token = employeeToken(own, EmployeeRole.COOK);
        for (String value : List.of("", "invalid", "9223372036854775808")) {
            mvc.perform(get("/api/v1/kitchen/orders")
                            .param("place_id", value)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        mvc.perform(get("/api/v1/kitchen/orders").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void foreignPlaceIsForbidden() throws Exception {
        mvc.perform(queueRequest(insertPlace(), insertPlace(), EmployeeRole.COOK))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void serviceChecksRolePlaceAndStatusWithoutHttpFilters() {
        long own = insertPlace();
        try {
            SecurityContextHolder.getContext()
                    .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            "customer", null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
            assertThatThrownBy(() -> service.getQueue(own, null)).isInstanceOf(AccessDeniedException.class);
            var employee = new EmployeePrincipal(1L, EmployeeRole.COOK, own, "Повар");
            SecurityContextHolder.getContext()
                    .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            employee, null, List.of(new SimpleGrantedAuthority("ROLE_COOK"))));
            assertThatThrownBy(() -> service.getQueue(own + 1, null)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> service.getQueue(own, OrderStatus.COMPLETED))
                    .isInstanceOfSatisfying(
                            ApiException.class,
                            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private long insertPlace() {
        return requireNonNull(jdbc.queryForObject("""
				INSERT INTO places (name, address, status, opening_time, closing_time, created_at)
				VALUES ('Тест очереди', 'Тестовый адрес', 'CLOSED', '10:00', '22:00', ?) RETURNING id
				""", Long.class, Timestamp.from(CREATED)));
    }

    private long insertOrder(long placeId, OrderStatus initial, Instant created, String modifiers) {
        long user =
                requireNonNull(jdbc.queryForObject("SELECT id FROM users WHERE phone = '+79000000001'", Long.class));
        BigDecimal amount = new BigDecimal(modifiers == null || "[]".equals(modifiers) ? "500.00" : "500.20");
        boolean cooking =
                initial == OrderStatus.COOKING || initial == OrderStatus.READY || initial == OrderStatus.COMPLETED;
        boolean ready = initial == OrderStatus.READY || initial == OrderStatus.COMPLETED;
        long id = requireNonNull(jdbc.queryForObject(
                """
				INSERT INTO orders (user_id, customer_name, place_id, total_amount, status, order_type, created_at,
				                    cooking_started_at, ready_at, completed_at, cancelled_at, cancellation_reason)
				VALUES (?, 'Имя из заказа', ?, ?, ?, 'PICKUP', ?, ?, ?, ?, ?, ?) RETURNING id
				""",
                Long.class,
                user,
                placeId,
                amount,
                initial.name(),
                Timestamp.from(created),
                cooking ? Timestamp.from(created.plusSeconds(60)) : null,
                ready ? Timestamp.from(created.plusSeconds(120)) : null,
                initial == OrderStatus.COMPLETED ? Timestamp.from(created.plusSeconds(180)) : null,
                initial == OrderStatus.CANCELLED ? Timestamp.from(created.plusSeconds(180)) : null,
                initial == OrderStatus.CANCELLED ? "OUT_OF_STOCK" : null));
        jdbc.update("""
				INSERT INTO order_items (order_id, menu_item_id, dish_name, base_price, quantity, subtotal, modifiers_snapshot)
				VALUES (?, NULL, 'Снимок шаурмы', 250.00, 2, ?, CAST(? AS jsonb))
				""", id, amount, modifiers);
        return id;
    }

    private MockHttpServletRequestBuilder queueRequest(long requestedPlace, long employeePlace, EmployeeRole role) {
        return get("/api/v1/kitchen/orders")
                .param("place_id", Long.toString(requestedPlace))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + employeeToken(employeePlace, role));
    }

    private MockHttpServletRequestBuilder orderRequest(long orderId, long employeePlace, EmployeeRole role) {
        return get("/api/v1/kitchen/orders/{id}", orderId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + employeeToken(employeePlace, role));
    }

    private String employeeToken(long placeId, EmployeeRole role) {
        return tokens.issue(
                "employee",
                Map.of("employee_id", 1L, "role", role.name(), "place_id", placeId, "full_name", "Сотрудник"));
    }
}
