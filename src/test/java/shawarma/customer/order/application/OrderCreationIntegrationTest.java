package shawarma.customer.order.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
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

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({PostgresTestConfiguration.class, OrderCreationIntegrationTest.FixedClockConfiguration.class})
@Transactional
class OrderCreationIntegrationTest {

    private static final String ORDERS = "/api/v1/orders";
    private static final String CODE_PATH = "$.code";
    private static final String MESSAGE_PATH = "$.message";

    private static final AtomicInteger PHONE_COUNTER = new AtomicInteger(3000);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private CartRepository cartRepository;

    @Autowired
    private EntityManager entityManager;

    private record Customer(long id, String token) {}

    private record TestModifier(long id, ModifierType type, String name, BigDecimal price) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfiguration {

        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Instant.parse("2026-11-07T12:00:00Z"), ZoneOffset.UTC);
        }
    }

    private Customer createCustomer() throws Exception {

        String phone = "+7900000" + String.format("%04d", PHONE_COUNTER.incrementAndGet());

        String registration = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "name", "Тестовый клиент",
                                "phone", phone,
                                "password", "customer-pass"))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        long userId = json.readTree(registration).get("user_id").asLong();

        String login = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("phone", phone, "password", "customer-pass"))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String token = json.readTree(login).get("access_token").asString();

        return new Customer(userId, token);
    }

    private MockHttpServletRequestBuilder bearer(MockHttpServletRequestBuilder request, Customer customer) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token());
    }

    private long placeId() {
        return jdbc.sql("""
                SELECT place_id
                FROM employees
                WHERE username = 'dev_vuz_cook'
                """).query(Long.class).single();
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
                """).param("place", placeId()).query(Long.class).single();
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
                """).param("placeId", placeId()).query(Long.class).single();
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
                        ModifierType.valueOf(rs.getString("type")),
                        rs.getString("name"),
                        rs.getBigDecimal("price")))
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
                """).param("place", placeId()).update();
    }

    private void addItemToCart(Customer customer, long dish, int quantity) throws Exception {

        String body = json.writeValueAsString(Map.of(
                "menu_item_id", dish,
                "quantity", quantity,
                "selected_modifiers", List.of()));

        mvc.perform(bearer(
                        post("/api/v1/cart/items")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body),
                        customer))
                .andExpect(status().isCreated());
    }

    private void addItemWithModifier(Customer customer, long dishId, TestModifier modifier) {

        long cartId = cartRepository.createCart(customer.id(), placeId(), Instant.now());

        cartRepository.addItem(
                cartId,
                dishId,
                1,
                List.of(new CartRepository.SavedModifier(
                        modifier.id(), modifier.type(), modifier.name(), modifier.price())));
    }

    private ResultActions createOrder(Customer customer) throws Exception {

        return mvc.perform(bearer(
                post(ORDERS).contentType(MediaType.APPLICATION_JSON).content("{\"order_type\":\"PICKUP\"}"), customer));
    }

    private long countOrders(Customer customer) {
        return jdbc.sql("""
                SELECT COUNT(*)
                FROM orders
                WHERE user_id = :userId
                """).param("userId", customer.id()).query(Long.class).single();
    }

    private long countCartItems(Customer customer) {
        return jdbc.sql("""
                SELECT COUNT(*)
                FROM cart_items ci
                JOIN carts c ON c.id = ci.cart_id
                WHERE c.user_id = :userId
                """).param("userId", customer.id()).query(Long.class).single();
    }

    private long latestOrderId(Customer customer) {
        return jdbc.sql("""
                SELECT id
                FROM orders
                WHERE user_id = :userId
                ORDER BY id DESC
                LIMIT 1
                """).param("userId", customer.id()).query(Long.class).single();
    }

    @Test
    void idempotencyKeyReplaysTheCurrentOrderAfterTheCartIsCleared() throws Exception {
        prepareOpenPlace();
        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);
        String key = "a7864407-a59e-475d-a656-734e77d7e271";

        mvc.perform(bearer(
                        post(ORDERS)
                                .header("Idempotency-Key", key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"order_type\":\"PICKUP\"}"),
                        customer))
                .andExpect(status().isCreated());
        long id = latestOrderId(customer);
        jdbc.sql("UPDATE orders SET status = 'COOKING' WHERE id = :id")
                .param("id", id)
                .update();
        entityManager.clear();

        mvc.perform(bearer(
                        post(ORDERS)
                                .header("Idempotency-Key", key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"),
                        customer))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.order_id").value(id))
                .andExpect(jsonPath("$.status").value("COOKING"));
        mvc.perform(bearer(
                        post(ORDERS)
                                .header("Idempotency-Key", key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"promo_code\":\"OTHER\"}"),
                        customer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ORDER_IDEMPOTENCY_CONFLICT"));

        assertThat(countOrders(customer)).isEqualTo(1);
        assertThat(countCartItems(customer)).isZero();
    }

    // ТЕСТ 1. Успешное оформление заказа

    @Test
    void successfulOrderIsSavedAndCartIsCleared() throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        BigDecimal price =
                jdbc.sql("""
                SELECT base_price
                FROM menu_items
                WHERE id = :dish
                """).param("dish", dish).query(BigDecimal.class).single();

        addItemToCart(customer, dish, 2);

        assertThat(countCartItems(customer)).isEqualTo(1);

        createOrder(customer)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        assertThat(countOrders(customer)).isEqualTo(1);
        assertThat(countCartItems(customer)).isZero();

        long orderId = latestOrderId(customer);

        String savedStatus =
                jdbc.sql("""
                SELECT status
                FROM orders
                WHERE id = :id
                """).param("id", orderId).query(String.class).single();

        String orderType =
                jdbc.sql("""
                SELECT order_type
                FROM orders
                WHERE id = :id
                """).param("id", orderId).query(String.class).single();

        BigDecimal total =
                jdbc.sql("""
                SELECT total_amount
                FROM orders
                WHERE id = :id
                """).param("id", orderId).query(BigDecimal.class).single();

        assertThat(savedStatus).isEqualTo("ACCEPTED");
        assertThat(orderType).isEqualTo("PICKUP");

        assertThat(total).isEqualByComparingTo(price.multiply(BigDecimal.valueOf(2)));

        long savedItems = jdbc.sql("""
                SELECT COUNT(*)
                FROM order_items
                WHERE order_id = :id
                """).param("id", orderId).query(Long.class).single();

        assertThat(savedItems).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null"})
    void missingOrderBodyReturns400AndPreservesCart(String body) throws Exception {

        prepareOpenPlace();
        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        mvc.perform(bearer(post(ORDERS).contentType(MediaType.APPLICATION_JSON).content(body), customer))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH).value("VALIDATION_ERROR"));

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    @Test
    void omittedOrderTypeDefaultsToPickup() throws Exception {

        prepareOpenPlace();
        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        mvc.perform(bearer(post(ORDERS).contentType(MediaType.APPLICATION_JSON).content("{}"), customer))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.order_type").value("PICKUP"));

        assertThat(countOrders(customer)).isEqualTo(1);
        assertThat(countCartItems(customer)).isZero();
    }

    // ТЕСТ 2. Пустая корзина

    @Test
    void emptyCartReturns400AndDoesNotCreateOrder() throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();

        createOrder(customer)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH).value("CART_EMPTY"));

        assertThat(countOrders(customer)).isZero();
    }

    // ТЕСТ 3. Точка PAUSED

    @Test
    void pausedPlaceReturns409AndPreservesCart() throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();

        addItemToCart(customer, dishId(), 1);

        jdbc.sql("""
                UPDATE places
                SET status = 'PAUSED'
                WHERE id = :place
                """).param("place", placeId()).update();

        createOrder(customer).andExpect(status().isConflict());

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 4. Точка CLOSING_SOON

    @Test
    void closingSoonPlaceReturns409AndPreservesCart() throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();

        addItemToCart(customer, dishId(), 1);

        jdbc.sql("""
                UPDATE places
                SET status = 'CLOSING_SOON'
                WHERE id = :place
                """).param("place", placeId()).update();

        createOrder(customer).andExpect(status().isConflict());

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 5. Недоступное блюдо

    @Test
    void unavailableDishReturns409AndPreservesCart() throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        addItemToCart(customer, dish, 1);

        jdbc.sql("""
                UPDATE menu_items
                SET is_available = false
                WHERE id = :dish
                """).param("dish", dish).update();

        createOrder(customer).andExpect(status().isConflict());

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 6. Архивное блюдо

    @Test
    void archivedDishReturns409AndPreservesCart() throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        addItemToCart(customer, dish, 1);

        jdbc.sql("""
                UPDATE menu_items
                SET is_archived = true
                WHERE id = :dish
                """).param("dish", dish).update();

        createOrder(customer).andExpect(status().isConflict());

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 7. Актуальная цена блюда

    @Test
    void currentPriceIsUsedInsteadOfOldCartPrice() throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        addItemToCart(customer, dish, 2);

        jdbc.sql("""
                UPDATE menu_items
                SET base_price = 350.00
                WHERE id = :dish
                """).param("dish", dish).update();

        createOrder(customer).andExpect(status().isCreated());

        long orderId = latestOrderId(customer);

        BigDecimal basePrice =
                jdbc.sql("""
                SELECT base_price
                FROM order_items
                WHERE order_id = :id
                """).param("id", orderId).query(BigDecimal.class).single();

        BigDecimal subtotal =
                jdbc.sql("""
                SELECT subtotal
                FROM order_items
                WHERE order_id = :id
                """).param("id", orderId).query(BigDecimal.class).single();

        assertThat(basePrice).isEqualByComparingTo("350.00");

        assertThat(subtotal).isEqualByComparingTo("700.00");
    }

    // ТЕСТ 8. Превышение лимита суммы

    @Test
    void orderAmountLimitReturnsErrorAndPreservesCart() throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        addItemToCart(customer, dish, 1);

        jdbc.sql("""
                UPDATE menu_items
                SET base_price = 99999999.99
                WHERE id = :dish
                """).param("dish", dish).update();

        jdbc.sql("""
                UPDATE cart_items
                SET quantity = 2
                WHERE cart_id = (
                    SELECT id
                    FROM carts
                    WHERE user_id = :userId
                )
                """).param("userId", customer.id()).update();

        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ORDER_AMOUNT_LIMIT_EXCEEDED"));

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 9. Авторизация обязательна

    @Test
    void orderCreationRequiresAuthentication() throws Exception {

        mvc.perform(post(ORDERS).contentType(MediaType.APPLICATION_JSON).content("{\"order_type\":\"PICKUP\"}"))
                .andExpect(status().isUnauthorized());
    }

    // ТЕСТ 10. Недоступный модификатор

    @Test
    void unavailableModifierReturns409AndPreservesCart() throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();

        long dish = findDishWithModifier();
        TestModifier modifier = findModifier(dish);

        addItemWithModifier(customer, dish, modifier);

        jdbc.sql("""
                UPDATE modifiers
                SET is_available = false
                WHERE id = :modifierId
                """).param("modifierId", modifier.id()).update();

        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ITEM_UNAVAILABLE"));

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 11. Сохранение модификатора в JSONB

    @Test
    void modifierSnapshotIsSavedToJsonb() throws Exception {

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
                """).param("modifierId", modifier.id()).update();

        createOrder(customer).andExpect(status().isCreated());

        long orderId = latestOrderId(customer);

        String savedName =
                jdbc.sql("""
                SELECT modifiers_snapshot -> 0 ->> 'name'
                FROM order_items
                WHERE order_id = :orderId
                """).param("orderId", orderId).query(String.class).single();

        BigDecimal savedPrice =
                jdbc.sql("""
                SELECT
                    (modifiers_snapshot -> 0 ->> 'price')::numeric
                FROM order_items
                WHERE order_id = :orderId
                """).param("orderId", orderId).query(BigDecimal.class).single();

        String savedType =
                jdbc.sql("""
                SELECT modifiers_snapshot -> 0 ->> 'type'
                FROM order_items
                WHERE order_id = :orderId
                """).param("orderId", orderId).query(String.class).single();

        assertThat(savedName).isEqualTo("Тестовая добавка");

        assertThat(savedPrice).isEqualByComparingTo("75.00");

        assertThat(savedType).isEqualTo(modifier.type().name());

        assertThat(countCartItems(customer)).isZero();
    }

    // ТЕСТ 12. Проверка времени создания заказа
    @Test
    void createdAtUsesInjectedClock() throws Exception {
        prepareOpenPlace();

        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        createOrder(customer).andExpect(status().isCreated());

        Instant createdAt = jdbc.sql("""
                    SELECT created_at
                    FROM orders
                    WHERE id = :orderId
                    """)
                .param("orderId", latestOrderId(customer))
                .query((rs, rowNum) -> rs.getTimestamp("created_at").toInstant())
                .single();

        assertThat(createdAt).isEqualTo(Instant.parse("2026-11-07T12:00:00Z"));
    }

    // Установка расписания точки для тестирования
    private void setPlaceSchedule(String opening, String closing) {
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
    void acceptsOrderSixteenMinutesBeforeClosing() throws Exception {

        setPlaceSchedule("09:00", "17:16");

        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        createOrder(customer).andExpect(status().isCreated());

        assertThat(countOrders(customer)).isEqualTo(1);
        assertThat(countCartItems(customer)).isZero();
    }

    // ТЕСТ 14. Ровно за 15 минут до закрытия
    @Test
    void acceptsOrderExactlyFifteenMinutesBeforeClosing() throws Exception {

        setPlaceSchedule("09:00", "17:15");

        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        createOrder(customer).andExpect(status().isCreated());

        assertThat(countOrders(customer)).isEqualTo(1);
        assertThat(countCartItems(customer)).isZero();
    }

    // ТЕСТ 15. За 14 минут до закрытия
    @Test
    void rejectsOrderFourteenMinutesBeforeClosing() throws Exception {

        setPlaceSchedule("09:00", "17:14");

        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("PLACE_NOT_ACCEPTING_ORDERS"));

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 16. До открытия точки
    @Test
    void rejectsOrderBeforeOpening() throws Exception {

        setPlaceSchedule("17:01", "23:00");

        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);

        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("PLACE_NOT_ACCEPTING_ORDERS"));

        assertThat(countOrders(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);
    }

    // ТЕСТ 17. Точность хранения 0.10
    @Test
    void storesExactTenKopecksWithoutRoundingLoss() throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        addItemToCart(customer, dish, 1);

        // Устанавливаем цену с копейками
        jdbc.sql("""
            UPDATE menu_items
            SET base_price = 100.10
            WHERE id = :dish
            """).param("dish", dish).update();

        createOrder(customer).andExpect(status().isCreated());

        BigDecimal amount = jdbc.sql("""
            SELECT total_amount
            FROM orders
            WHERE id = :id
            """)
                .param("id", latestOrderId(customer))
                .query(BigDecimal.class)
                .single();

        // Проверяем, что копейки сохранились точно
        assertThat(amount).isEqualByComparingTo("100.10");
    }

    @Test
    void sumsActiveOrdersBeforeDiscountOnceAndCountsAllUnitsAcrossPlaces() throws Exception {
        prepareOpenPlace();
        Customer customer = createCustomer();
        long dish = dishId();
        jdbc.sql("""
                INSERT INTO orders (user_id, customer_name, place_id, total_amount, status, created_at, completed_at)
                VALUES (:user, 'Клиент', :place, 200, 'COMPLETED', '2026-11-06T10:00Z', '2026-11-06T10:30Z')
                """).param("user", customer.id()).param("place", placeId()).update();
        long ready =
                jdbc.sql("""
                WITH promo AS (
                    INSERT INTO promo_codes (code, discount_type, discount_value, created_at)
                    VALUES ('ACTIVE_TEST', 'FIXED', 7000, '2026-11-06T09:00Z') RETURNING id
                )
                INSERT INTO orders (user_id, customer_name, place_id, total_amount, discount_amount, promo_code_id,
                                    status, created_at, ready_at)
                SELECT :user, 'Клиент', place_id, 15000, 7000, promo.id,
                       'READY', '2026-11-07T11:30Z', '2026-11-07T11:45Z'
                FROM employees CROSS JOIN promo WHERE username = 'dev_hub_cook'
                RETURNING id
                """).param("user", customer.id()).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO order_items (order_id, dish_name, base_price, quantity, subtotal)
                VALUES (:id, 'А', 500, 24, 12000), (:id, 'Б', 2000, 5, 10000)
                """).param("id", ready).update();
        addItemToCart(customer, dish, 2);
        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ORDER_QUANTITY_LIMIT_EXCEEDED"))
                .andExpect(jsonPath(MESSAGE_PATH)
                        .value("Лимит на активные заказы за последние 24 часа — 30 шт. В этом заказе доступно 1 шт."));
        jdbc.sql("UPDATE cart_items SET quantity = 1 WHERE cart_id = (SELECT id FROM carts WHERE user_id = :user)")
                .param("user", customer.id())
                .update();
        jdbc.sql("UPDATE menu_items SET base_price = 13000.01 WHERE id = :id")
                .param("id", dish)
                .update();
        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ORDER_VALUE_LIMIT_EXCEEDED"))
                .andExpect(jsonPath(MESSAGE_PATH)
                        .value("Лимит на активные заказы за последние 24 часа до скидок — 35000.00 ₽. "
                                + "В этом заказе доступно 13000.00 ₽."));
        jdbc.sql("UPDATE menu_items SET base_price = 13000 WHERE id = :id")
                .param("id", dish)
                .update();
        createOrder(customer).andExpect(status().isCreated());
        addItemToCart(customer, dish, 1);
        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ACTIVE_ORDER_LIMIT_EXCEEDED"))
                .andExpect(
                        jsonPath(MESSAGE_PATH).value(org.hamcrest.Matchers.containsString("за последние 24 часа (2)")));
        assertThat(countCartItems(customer)).isOne();
    }

    @Test
    void releasesAllLimitsExactlyAfter24HoursWithoutClosingTheOrder() throws Exception {
        prepareOpenPlace();
        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);
        long ready = jdbc.sql("""
                INSERT INTO orders (user_id, customer_name, place_id, total_amount, status, created_at, ready_at)
                VALUES (:user, 'Клиент', :place, 3000, 'READY', '2026-11-06T12:00:00.000001Z', '2026-11-06T12:20Z')
                RETURNING id
                """)
                .param("user", customer.id())
                .param("place", placeId())
                .query(Long.class)
                .single();
        jdbc.sql("""
                INSERT INTO order_items (order_id, dish_name, base_price, quantity, subtotal)
                VALUES (:id, 'А', 100, 30, 3000)
                """).param("id", ready).update();
        jdbc.sql("UPDATE menu_items SET base_price = 4000 WHERE id = :id")
                .param("id", dishId())
                .update();
        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ACTIVE_ORDER_LIMIT_EXCEEDED"));

        jdbc.sql("UPDATE orders SET created_at = '2026-11-06T12:00Z' WHERE id = :id")
                .param("id", ready)
                .update();
        createOrder(customer).andExpect(status().isCreated());
        assertThat(jdbc.sql("SELECT status FROM orders WHERE id = :id")
                        .param("id", ready)
                        .query(String.class)
                        .single())
                .isEqualTo("READY");
    }

    @Test
    void noShowsAtDifferentPlacesOnTheSameDayAreSeparateVisits() throws Exception {
        prepareOpenPlace();
        Customer customer = createCustomer();
        addItemToCart(customer, dishId(), 1);
        jdbc.sql("""
                INSERT INTO orders (user_id, customer_name, place_id, total_amount, status, created_at,
                                    ready_at, cancelled_at, cancellation_reason, no_show_date)
                SELECT :user, 'Клиент', place_id, 100, 'CANCELLED', '2026-11-06T10:00Z',
                       '2026-11-06T10:30Z', '2026-11-06T11:00Z', 'CLIENT_NO_SHOW', '2026-11-06'
                FROM employees WHERE username IN ('dev_vuz_cook', 'dev_hub_cook')
                """).param("user", customer.id()).update();
        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ORDER_TEMPORARILY_RESTRICTED"));
    }

    @ParameterizedTest
    @CsvSource({"2026-11-05T12:00:00Z,17:00:00", "2026-11-05T12:00:00.900Z,17:00:01"})
    void restrictsForFullPeriodBasedOnLastTwoOwnNoShows(String lastNoShow, String displayedEnd) throws Exception {
        prepareOpenPlace();
        Customer customer = createCustomer();
        Customer other = createCustomer();
        addItemToCart(customer, dishId(), 1);
        // Предпоследняя неявка уже за пределами 30 дней, но на момент последней попадала в окно.
        jdbc.sql("""
                INSERT INTO orders (user_id, customer_name, place_id, total_amount, status, created_at,
                                    ready_at, cancelled_at, cancellation_reason, no_show_date)
                SELECT owner_id, 'Клиент', :place, 100, 'CANCELLED', t - interval '1 hour',
                       t - interval '30 minutes', t, reason, visit_date
                FROM (VALUES (:user, timestamptz '2026-09-01T12:00Z', 'CLIENT_NO_SHOW', date '2026-09-01'),
                             (:user, timestamptz '2026-10-07T12:00Z', 'CLIENT_NO_SHOW', date '2026-10-07'),
                             (:user, timestamptz '2026-11-03T11:00Z', 'CLIENT_NO_SHOW', NULL),
                             (:user, :lastNoShow, 'CLIENT_NO_SHOW', date '2026-11-05'),
                             (:user, timestamptz '2026-11-05T13:00Z', 'CLIENT_NO_SHOW', date '2026-11-05'),
                             (:user, timestamptz '2026-11-06T12:00Z', 'TECHNICAL_FAILURE', NULL),
                             (:other, timestamptz '2026-11-07T11:00Z', 'CLIENT_NO_SHOW', date '2026-11-07'))
                AS incidents(owner_id, t, reason, visit_date)
                """)
                .param("user", customer.id())
                .param("other", other.id())
                .param("lastNoShow", OffsetDateTime.parse(lastNoShow))
                .param("place", placeId())
                .update();
        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ORDER_TEMPORARILY_RESTRICTED"))
                .andExpect(jsonPath(MESSAGE_PATH)
                        .value(org.hamcrest.Matchers.containsString("08.11.2026 " + displayedEnd)));
        assertThat(countCartItems(customer)).isOne();
        jdbc.sql("""
                UPDATE orders SET no_show_date = NULL
                WHERE user_id = :user AND cancelled_at = '2026-10-07T12:00Z'
                """).param("user", customer.id()).update();
        createOrder(customer).andExpect(status().isCreated());
    }

    // ТЕСТ 18. Максимально допустимая сумма
    @Test
    void exactTechnicalMaximumStillExceedsCustomerLimit() throws Exception {

        prepareOpenPlace();

        Customer customer = createCustomer();
        long dish = dishId();

        addItemToCart(customer, dish, 1);

        jdbc.sql("""
                    UPDATE menu_items
                    SET base_price = 99999999.99
                    WHERE id = :dish
                    """).param("dish", dish).update();

        createOrder(customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ORDER_VALUE_LIMIT_EXCEEDED"));
    }
}
