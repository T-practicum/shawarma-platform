package shawarma.customer.order.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({PostgresTestConfiguration.class, OrderCreationIntegrationTest.FixedClockConfiguration.class})
class OrderCreationConcurrencyIntegrationTest {

    private static final String ORDERS = "/api/v1/orders";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private record Customer(long id, String token) {}

    private Customer createCustomer() throws Exception {
        // Уникальный номер для каждого запуска теста
        String phone = "+79"
                + String.format("%09d", Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L));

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

    private long placeId() {
        return jdbc.sql("""
                SELECT place_id
                FROM employees
                WHERE username = 'dev_vuz_cook'
                """).query(Long.class).single();
    }

    private long dishId(long placeId) {
        return jdbc.sql("""
                SELECT id
                FROM menu_items
                WHERE place_id = :placeId
                  AND is_available = true
                  AND is_archived = false
                ORDER BY id
                LIMIT 1
                """).param("placeId", placeId).query(Long.class).single();
    }

    private void prepareOpenPlace(long placeId) {
        jdbc.sql("""
                UPDATE places
                SET status = 'OPEN',
                    opening_time = '00:00',
                    closing_time = '23:59',
                    paused_until = NULL,
                    pause_started_at = NULL
                WHERE id = :placeId
                """).param("placeId", placeId).update();
    }

    private void addItemToCart(Customer customer, long dishId) throws Exception {
        mvc.perform(post("/api/v1/cart/items")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(
                                Map.of("menu_item_id", dishId, "quantity", 1, "selected_modifiers", List.of()))))
                .andExpect(status().isCreated());
    }

    private MvcResult createOrder(Customer customer) throws Exception {
        return mvc.perform(post(ORDERS)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"order_type\":\"PICKUP\"}"))
                .andReturn();
    }

    private long countOrders(long userId) {
        return jdbc.sql("""
                SELECT COUNT(*)
                FROM orders
                WHERE user_id = :userId
                """).param("userId", userId).query(Long.class).single();
    }

    private long countCartItems(long userId) {
        return jdbc.sql("""
                SELECT COUNT(*)
                FROM cart_items ci
                JOIN carts c ON c.id = ci.cart_id
                WHERE c.user_id = :userId
                """).param("userId", userId).query(Long.class).single();
    }

    @Test
    void concurrentOrderRequestsCreateOnlyOneOrder() throws Exception {

        long placeId = placeId();
        prepareOpenPlace(placeId);

        Customer customer = createCustomer();
        addItemToCart(customer, dishId(placeId));

        assertThat(countCartItems(customer.id())).isEqualTo(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<MvcResult> task = () -> {
            ready.countDown();

            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Не дождались начала теста");
            }

            return createOrder(customer);
        };

        try {
            Future<MvcResult> first = executor.submit(task);
            Future<MvcResult> second = executor.submit(task);

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();

            start.countDown();

            MvcResult firstResult = first.get(30, TimeUnit.SECONDS);

            MvcResult secondResult = second.get(30, TimeUnit.SECONDS);

            List<Integer> statuses = List.of(
                    firstResult.getResponse().getStatus(),
                    secondResult.getResponse().getStatus());

            // Один запрос создаёт заказ,
            // второй получает ошибку пустой корзины.
            assertThat(statuses).containsExactlyInAnyOrder(201, 400);

            MvcResult rejected = statuses.get(0) == 400 ? firstResult : secondResult;

            assertThat(json.readTree(rejected.getResponse().getContentAsString())
                            .get("code")
                            .asString())
                    .isEqualTo("CART_EMPTY");

            // В базе должен быть только один заказ.
            assertThat(countOrders(customer.id())).isEqualTo(1);

            // Корзина после оформления должна быть пустой.
            assertThat(countCartItems(customer.id())).isZero();

        } finally {
            start.countDown();
            executor.shutdownNow();
            awaitTermination(executor);
        }
    }

    @Test
    void concurrentRetriesReturnTheSameOrderAndRedeemPromoOnce() throws Exception {
        long placeId = placeId();
        prepareOpenPlace(placeId);
        Customer customer = createCustomer();
        addItemToCart(customer, dishId(placeId));
        String code = "IDEMPOTENT-ORDER";
        jdbc.sql("""
                INSERT INTO promo_codes (code, user_id, discount_type, discount_value, max_uses, created_at)
                VALUES (:code, :userId, 'PERCENT', 10, 1, CURRENT_TIMESTAMP)
                """).param("code", code).param("userId", customer.id()).update();

        String key = UUID.randomUUID().toString();
        String body = json.writeValueAsString(Map.of("promo_code", code));
        var start = new CountDownLatch(1);
        Callable<Long> checkout = () -> {
            assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
            var response = mvc.perform(post(ORDERS)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
                            .header("Idempotency-Key", key)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isCreated())
                    .andReturn()
                    .getResponse();
            return json.readTree(response.getContentAsString()).get("order_id").asLong();
        };

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(checkout);
            var second = executor.submit(checkout);
            start.countDown();
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(second.get(30, TimeUnit.SECONDS));
        }

        assertThat(countOrders(customer.id())).isEqualTo(1);
        assertThat(jdbc.sql("SELECT used_count FROM promo_codes WHERE code = :code")
                        .param("code", code)
                        .query(Long.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    void concurrentOrderAndStopList() throws Exception {

        long placeId = placeId();
        prepareOpenPlace(placeId);

        long menuItemId = dishId(placeId);

        Customer customer = createCustomer();
        addItemToCart(customer, menuItemId);

        assertThat(countCartItems(customer.id())).isEqualTo(1);

        CountDownLatch stopListUpdated = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);

        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        // Сохраняем исходное значение для восстановления.
        Boolean originalAvailability =
                jdbc.sql("""
            SELECT is_available
            FROM menu_items
            WHERE id = :id
            """).param("id", menuItemId).query(Boolean.class).single();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {

            // Поток 1: отключает блюдо, но не фиксирует транзакцию.
            Future<?> stopListFuture = executor.submit(() -> {
                transaction.executeWithoutResult(status -> {
                    jdbc.sql("""
                        UPDATE menu_items
                        SET is_available = false
                        WHERE id = :id
                        """).param("id", menuItemId).update();

                    stopListUpdated.countDown();

                    try {
                        if (!allowCommit.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("Не дождались разрешения COMMIT");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                });
            });

            assertThat(stopListUpdated.await(10, TimeUnit.SECONDS)).isTrue();

            // Поток 2: пытается оформить заказ.
            Future<MvcResult> orderFuture = executor.submit(() -> createOrder(customer));

            // Пока транзакция стоп-листа открыта,
            // оформление не должно завершиться.
            try {
                orderFuture.get(500, TimeUnit.MILLISECONDS);

                throw new AssertionError("Оформление завершилось до COMMIT стоп-листа");

            } catch (TimeoutException expected) {
                // Ожидаем: запрос ещё не завершился.
            }

            // Разрешаем фиксацию стоп-листа.
            allowCommit.countDown();

            stopListFuture.get(30, TimeUnit.SECONDS);

            MvcResult result = orderFuture.get(30, TimeUnit.SECONDS);

            // Оформление должно быть отклонено.
            assertThat(result.getResponse().getStatus()).isEqualTo(409);

            String errorCode = json.readTree(result.getResponse().getContentAsString())
                    .get("code")
                    .asString();

            assertThat(errorCode).isEqualTo("ITEM_UNAVAILABLE");

            // Заказ не должен появиться.
            assertThat(countOrders(customer.id())).isZero();

            // Корзина должна сохраниться.
            assertThat(countCartItems(customer.id())).isEqualTo(1);

        } finally {

            allowCommit.countDown();

            executor.shutdownNow();
            awaitTermination(executor);

            // Возвращаем блюду исходную доступность.
            jdbc.sql("""
                UPDATE menu_items
                SET is_available = :available
                WHERE id = :id
                """)
                    .param("available", originalAvailability)
                    .param("id", menuItemId)
                    .update();
        }
    }

    private static void awaitTermination(ExecutorService executor) throws InterruptedException {
        assertThat(executor.awaitTermination(15, TimeUnit.SECONDS))
                .as("Потоки оформления заказа должны завершиться до очистки")
                .isTrue();
    }
}
