
package shawarma.customer.order.application;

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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import shawarma.customer.cart.persistence.CartRepository;
import shawarma.shared.menu.ModifierType;
import shawarma.support.PostgresTestConfiguration;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({
        PostgresTestConfiguration.class,
        OrderCreationIntegrationTest.TestClockConfiguration.class
})
@Transactional
class OrderCreationIntegrationTest {

    private static final String ORDERS = "/api/v1/orders";

    private static final AtomicInteger PHONE_COUNTER =
            new AtomicInteger(3000);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private CartRepository cartRepository;

    private record Customer(long id, String token) {}

    private record TestModifier(
            long id,
            ModifierType type,
            String name,
            BigDecimal price
    ) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class TestClockConfiguration {

        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(
                    Instant.parse("2026-11-07T12:00:00Z"),
                    ZoneOffset.UTC
            );
        }
    }

    private Customer createCustomer() throws Exception {

        String phone = "+7900000" +
                String.format("%04d",
                        PHONE_COUNTER.incrementAndGet());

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
                .get("user_id")
                .asLong();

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
                .get("access_token")
                .asString();

        return new Customer(userId, token);
    }

    private MockHttpServletRequestBuilder bearer(
            MockHttpServletRequestBuilder request,
            Customer customer
    ) {
        return request.header(
                HttpHeaders.AUTHORIZATION,
                "Bearer " + customer.token()
        );
    }

    private long placeId() {
        return jdbc.sql("""
                SELECT place_id
                FROM employees
                WHERE username = 'dev_vuz_cook'
                """)
                .query(Long.class)
                .single();
    }

    private long dishId() {
        return jdbc.sql("""
                SELECT id
                FROM menu_items
                WHERE place_id = :place
                  AND is_available = true
                  AND is_archived = false
                ORDER BY id
                LIMIT 1
                """)
                .param("place", placeId())
                .query(Long.class)
                .single();
    }

    private long findDishWithModifier() {
        return jdbc.sql("""
                SELECT mi.id
                FROM menu_items mi
                JOIN modifiers m
                    ON m.menu_item_id = mi.id
                WHERE mi.place_id = :placeId
                  AND mi.is_available = true
                  AND mi.is_archived = false
                  AND m.is_available = true
                ORDER BY mi.id
                LIMIT 1
                """)
                .param("placeId", placeId())
                .query(Long.class)
                .single();
    }

    private TestModifier findModifier(long dishId) {
        return jdbc.sql("""
                SELECT id, type, name, price
                FROM modifiers
                WHERE menu_item_id = :dishId
                  AND is_available = true
                ORDER BY id
                LIMIT 1
                """)
                .param("dishId", dishId)
                .query((rs, rowNum) -> new TestModifier(
                        rs.getLong("id"),
                        ModifierType.valueOf(
                                rs.getString("type")),
                        rs.getString("name"),
                        rs.getBigDecimal("price")
                ))
                .single();
    }

    private void prepareOpenPlace() {
        jdbc.sql("""
                UPDATE places
                SET status = 'OPEN',
                    opening_time = '00:00',
                    closing_time = '23:59',
                    paused_until = NULL,
                    pause_started_at = NULL
                WHERE id = :place
                """)
                .param("place", placeId())
                .update();
    }

    private void addItemToCart(
            Customer customer,
            long dish,
            int quantity
    ) throws Exception {

        String body = json.writeValueAsString(Map.of(
                "menu_item_id", dish,
                "quantity", quantity,
                "selected_modifiers", List.of()
        ));

        mvc.perform(
                        bearer(
                                post("/api/v1/cart/items")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body),
                                customer
                        )
                )
                .andExpect(status().isCreated());
    }

    private void addItemWithModifier(
            Customer customer,
            long dishId,
            TestModifier modifier
    ) {

        long cartId = cartRepository.createCart(
                customer.id(),
                placeId(),
                Instant.now()
        );

        cartRepository.addItem(
                cartId,
                dishId,
                1,
                List.of(new CartRepository.SavedModifier(
                        modifier.id(),
                        modifier.type(),
                        modifier.name(),
                        modifier.price()
                ))
        );
    }

    private ResultActions createOrder(Customer customer)
            throws Exception {

        return mvc.perform(
                bearer(
                        post(ORDERS)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"order_type\":\"PICKUP\"}"),
                        customer
                )
        );
    }

    private long countOrders(Customer customer) {
        return jdbc.sql("""
                SELECT COUNT(*)
                FROM orders
                WHERE user_id = :userId
                """)
                .param("userId", customer.id())
                .query(Long.class)
                .single();
    }

    private long countCartItems(Customer customer) {
        return jdbc.sql("""
                SELECT COUNT(*)
                FROM cart_items ci
                JOIN carts c ON c.id = ci.cart_id
                WHERE c.user_id = :userId
                """)
                .param("userId", customer.id())
                .query(Long.class)
                .single();
    }

    private long latestOrderId(Customer customer) {
        return jdbc.sql("""
                SELECT id
                FROM orders
                WHERE user_id = :userId
                ORDER BY id DESC
                LIMIT 1
                """)
                .param("userId", customer.id())
                .query(Long.class)
                .single();
    }

    // ТЕСТ 1. Успешное оформление заказа

    @Test
    void successfulOrderIsSavedAndCartIsCleared()
            throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        BigDecimal price = jdbc.sql("""
                SELECT base_price
                FROM menu_items
                WHERE id = :dish
                """)
                .param("dish", dish)
                .query(BigDecimal.class)
                .single();

        addItemToCart(customer, dish, 2);

        assertThat(countCartItems(customer)).isEqualTo(1);

        createOrder(customer)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status")
                        .value("ACCEPTED"));

        assertThat(countOrders(customer)).isEqualTo(1);
        assertThat(countCartItems(customer)).isZero();

        long orderId = latestOrderId(customer);

        String savedStatus = jdbc.sql("""
                SELECT status
                FROM orders
                WHERE id = :id
                """)
                .param("id", orderId)
                .query(String.class)
                .single();

        String orderType = jdbc.sql("""
                SELECT order_type
                FROM orders
                WHERE id = :id
                """)
                .param("id", orderId)
                .query(String.class)
                .single();

        BigDecimal total = jdbc.sql("""
                SELECT total_amount
                FROM orders
                WHERE id = :id
                """)
                .param("id", orderId)
                .query(BigDecimal.class)
                .single();

        assertThat(savedStatus).isEqualTo("ACCEPTED");
        assertThat(orderType).isEqualTo("PICKUP");

        assertThat(total).isEqualByComparingTo(
                price.multiply(BigDecimal.valueOf(2))
        );

        long savedItems = jdbc.sql("""
                SELECT COUNT(*)
                FROM order_items
                WHERE order_id = :id
                """)
                .param("id", orderId)
                .query(Long.class)
                .single();

        assertThat(savedItems).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null"})
    void missingOrderBodyReturns400AndPreservesCart(String body)
            throws Exception {

        prepareOpenPlace();
        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        mvc.perform(bearer(
                        post(ORDERS)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body),
                        customer))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    @Test
    void omittedOrderTypeDefaultsToPickup() throws Exception {

        prepareOpenPlace();
        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        mvc.perform(bearer(
                        post(ORDERS)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"),
                        customer))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.order_type").value("PICKUP"));

        assertThat(countOrders(customer)).isEqualTo(1);
        assertThat(countCartItems(customer)).isZero();
    }

    // ТЕСТ 2. Пустая корзина

    @Test
    void emptyCartReturns400AndDoesNotCreateOrder()
            throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();

        createOrder(customer)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code")
                        .value("CART_EMPTY"));

        assertThat(countOrders(customer)).isZero();
    }

    // ТЕСТ 3. Точка PAUSED

    @Test
    void pausedPlaceReturns409AndPreservesCart()
            throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();

        addItemToCart(customer, dishId(), 1);

        jdbc.sql("""
                UPDATE places
                SET status = 'PAUSED'
                WHERE id = :place
                """)
                .param("place", placeId())
                .update();

        createOrder(customer)
                .andExpect(status().isConflict());

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 4. Точка CLOSING_SOON

    @Test
    void closingSoonPlaceReturns409AndPreservesCart()
            throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();

        addItemToCart(customer, dishId(), 1);

        jdbc.sql("""
                UPDATE places
                SET status = 'CLOSING_SOON'
                WHERE id = :place
                """)
                .param("place", placeId())
                .update();

        createOrder(customer)
                .andExpect(status().isConflict());

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 5. Недоступное блюдо

    @Test
    void unavailableDishReturns409AndPreservesCart()
            throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        addItemToCart(customer, dish, 1);

        jdbc.sql("""
                UPDATE menu_items
                SET is_available = false
                WHERE id = :dish
                """)
                .param("dish", dish)
                .update();

        createOrder(customer)
                .andExpect(status().isConflict());

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 6. Архивное блюдо

    @Test
    void archivedDishReturns409AndPreservesCart()
            throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        addItemToCart(customer, dish, 1);

        jdbc.sql("""
                UPDATE menu_items
                SET is_archived = true
                WHERE id = :dish
                """)
                .param("dish", dish)
                .update();

        createOrder(customer)
                .andExpect(status().isConflict());

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 7. Актуальная цена блюда

    @Test
    void currentPriceIsUsedInsteadOfOldCartPrice()
            throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        addItemToCart(customer, dish, 2);

        jdbc.sql("""
                UPDATE menu_items
                SET base_price = 350.00
                WHERE id = :dish
                """)
                .param("dish", dish)
                .update();

        createOrder(customer)
                .andExpect(status().isCreated());

        long orderId = latestOrderId(customer);

        BigDecimal basePrice = jdbc.sql("""
                SELECT base_price
                FROM order_items
                WHERE order_id = :id
                """)
                .param("id", orderId)
                .query(BigDecimal.class)
                .single();

        BigDecimal subtotal = jdbc.sql("""
                SELECT subtotal
                FROM order_items
                WHERE order_id = :id
                """)
                .param("id", orderId)
                .query(BigDecimal.class)
                .single();

        assertThat(basePrice)
                .isEqualByComparingTo("350.00");

        assertThat(subtotal)
                .isEqualByComparingTo("700.00");
    }

    // ТЕСТ 8. Превышение лимита суммы

    @Test
    void orderAmountLimitReturnsErrorAndPreservesCart()
            throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        addItemToCart(customer, dish, 1);

        jdbc.sql("""
                UPDATE menu_items
                SET base_price = 99999999.99
                WHERE id = :dish
                """)
                .param("dish", dish)
                .update();

        jdbc.sql("""
                UPDATE cart_items
                SET quantity = 2
                WHERE cart_id = (
                    SELECT id
                    FROM carts
                    WHERE user_id = :userId
                )
                """)
                .param("userId", customer.id())
                .update();

        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code")
                        .value("ORDER_AMOUNT_LIMIT_EXCEEDED"));

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 9. Авторизация обязательна

    @Test
    void orderCreationRequiresAuthentication()
            throws Exception {

        mvc.perform(
                        post(ORDERS)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"order_type\":\"PICKUP\"}")
                )
                .andExpect(status().isUnauthorized());
    }

    // ТЕСТ 10. Недоступный модификатор

    @Test
    void unavailableModifierReturns409AndPreservesCart()
            throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();

        long dish = findDishWithModifier();
        TestModifier modifier = findModifier(dish);

        addItemWithModifier(customer, dish, modifier);

        jdbc.sql("""
                UPDATE modifiers
                SET is_available = false
                WHERE id = :modifierId
                """)
                .param("modifierId", modifier.id())
                .update();

        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code")
                        .value("ITEM_UNAVAILABLE"));

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 11. Сохранение модификатора в JSONB

    @Test
    void modifierSnapshotIsSavedToJsonb()
            throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();

        long dish = findDishWithModifier();
        TestModifier modifier = findModifier(dish);

        addItemWithModifier(customer, dish, modifier);

        jdbc.sql("""
                UPDATE modifiers
                SET name = 'Тестовая добавка',
                    price = 75.00
                WHERE id = :modifierId
                """)
                .param("modifierId", modifier.id())
                .update();

        createOrder(customer)
                .andExpect(status().isCreated());

        long orderId = latestOrderId(customer);

        String savedName = jdbc.sql("""
                SELECT modifiers_snapshot -> 0 ->> 'name'
                FROM order_items
                WHERE order_id = :orderId
                """)
                .param("orderId", orderId)
                .query(String.class)
                .single();

        BigDecimal savedPrice = jdbc.sql("""
                SELECT
                    (modifiers_snapshot -> 0 ->> 'price')::numeric
                FROM order_items
                WHERE order_id = :orderId
                """)
                .param("orderId", orderId)
                .query(BigDecimal.class)
                .single();

        String savedType = jdbc.sql("""
                SELECT modifiers_snapshot -> 0 ->> 'type'
                FROM order_items
                WHERE order_id = :orderId
                """)
                .param("orderId", orderId)
                .query(String.class)
                .single();

        assertThat(savedName)
                .isEqualTo("Тестовая добавка");

        assertThat(savedPrice)
                .isEqualByComparingTo("75.00");

        assertThat(savedType)
                .isEqualTo(modifier.type().name());

        assertThat(countCartItems(customer)).isZero();
    }



    // ТЕСТ 12. Проверка времени создания заказа
    @Test
    void createdAtUsesInjectedClock() throws Exception {
        prepareOpenPlace();

        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        createOrder(customer)
                .andExpect(status().isCreated());

        Instant createdAt = jdbc.sql("""
                    SELECT created_at
                    FROM orders
                    WHERE id = :orderId
                    """)
                .param("orderId", latestOrderId(customer))
                .query((rs, rowNum) ->
                        rs.getTimestamp("created_at").toInstant())
                .single();

        assertThat(createdAt)
                .isEqualTo(Instant.parse("2026-11-07T12:00:00Z"));
    }

    // Установка расписания точки для тестирования
    private void setPlaceSchedule(
            String opening,
            String closing
    ) {
        jdbc.sql("""
                    UPDATE places
                    SET status = 'OPEN',
                        opening_time = CAST(:opening AS time),
                        closing_time = CAST(:closing AS time),
                        paused_until = NULL,
                        pause_started_at = NULL
                    WHERE id = :placeId
                    """)
                .param("opening", opening)
                .param("closing", closing)
                .param("placeId", placeId())
                .update();
    }

    // Фиксированное время тестов: 17:00 по Уфе

    // ТЕСТ 13. За 16 минут до закрытия
    @Test
    void acceptsOrderSixteenMinutesBeforeClosing()
            throws Exception {

        setPlaceSchedule("09:00", "17:16");

        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        createOrder(customer)
                .andExpect(status().isCreated());

        assertThat(countOrders(customer)).isEqualTo(1);
        assertThat(countCartItems(customer)).isZero();
    }

    // ТЕСТ 14. Ровно за 15 минут до закрытия
    @Test
    void acceptsOrderExactlyFifteenMinutesBeforeClosing()
            throws Exception {

        setPlaceSchedule("09:00", "17:15");

        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        createOrder(customer)
                .andExpect(status().isCreated());

        assertThat(countOrders(customer)).isEqualTo(1);
        assertThat(countCartItems(customer)).isZero();
    }

    // ТЕСТ 15. За 14 минут до закрытия
    @Test
    void rejectsOrderFourteenMinutesBeforeClosing()
            throws Exception {

        setPlaceSchedule("09:00", "17:14");

        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code")
                        .value("PLACE_NOT_ACCEPTING_ORDERS"));

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 16. До открытия точки
    @Test
    void rejectsOrderBeforeOpening()
            throws Exception {

        setPlaceSchedule("17:01", "23:00");

        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code")
                        .value("PLACE_NOT_ACCEPTING_ORDERS"));

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 17. Точность хранения 0.10
    @Test
    void storesExactTenKopecksWithoutRoundingLoss()
            throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        addItemToCart(customer, dish, 1);

        // Устанавливаем цену с копейками
        jdbc.sql("""
            UPDATE menu_items
            SET base_price = 100.10
            WHERE id = :dish
            """)
                .param("dish", dish)
                .update();

        createOrder(customer)
                .andExpect(status().isCreated());

        BigDecimal amount = jdbc.sql("""
            SELECT total_amount
            FROM orders
            WHERE id = :id
            """)
                .param("id", latestOrderId(customer))
                .query(BigDecimal.class)
                .single();

        // Проверяем, что копейки сохранились точно
        assertThat(amount)
                .isEqualByComparingTo("100.10");
    }

    // ТЕСТ 18. Максимально допустимая сумма
    @Test
    void acceptsExactMaximumOrderAmount()
            throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        addItemToCart(customer, dish, 1);

        jdbc.sql("""
                    UPDATE menu_items
                    SET base_price = 99999999.99
                    WHERE id = :dish
                    """)
                .param("dish", dish)
                .update();

        createOrder(customer)
                .andExpect(status().isCreated());

        BigDecimal amount = jdbc.sql("""
                    SELECT total_amount
                    FROM orders
                    WHERE id = :id
                    """)
                .param("id", latestOrderId(customer))
                .query(BigDecimal.class)
                .single();

        assertThat(amount)
                .isEqualByComparingTo("99999999.99");
    }
}
