package shawarma.customer.order.application;

import org.junit.jupiter.api.Test;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import shawarma.support.PostgresTestConfiguration;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({
        PostgresTestConfiguration.class,
        OrderCreationRollbackIntegrationTest.TestClockConfiguration.class
})
class OrderCreationRollbackIntegrationTest {

    private static final String ORDERS = "/api/v1/orders";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager
            transactionManager;

    private record Customer(long id, String token) {}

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

    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactionManager);
    }

    private Customer createCustomer() throws Exception {

        String phone = "+79" +
                String.format(
                        "%09d",
                        Math.abs(
                                UUID.randomUUID()
                                        .getMostSignificantBits()
                                        % 1_000_000_000L
                        )
                );

        String registration = mvc.perform(
                        post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(Map.of(
                                        "name", "Тест отката",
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
                WHERE place_id = :placeId
                  AND is_available = true
                  AND is_archived = false
                ORDER BY id
                LIMIT 1
                """)
                .param("placeId", placeId())
                .query(Long.class)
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
                WHERE id = :placeId
                """)
                .param("placeId", placeId())
                .update();
    }

    private void addItemToCart(
            Customer customer,
            long dish
    ) throws Exception {

        mvc.perform(
                        post("/api/v1/cart/items")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + customer.token()
                                )
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(Map.of(
                                        "menu_item_id", dish,
                                        "quantity", 1,
                                        "selected_modifiers",
                                        java.util.List.of()
                                )))
                )
                .andExpect(status().isCreated());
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

    private long countOrderItems(Customer customer) {
        return jdbc.sql("""
                SELECT COUNT(*)
                FROM order_items oi
                JOIN orders o ON o.id = oi.order_id
                WHERE o.user_id = :userId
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

    private long promoUses() {
        return jdbc.sql("SELECT used_count FROM promo_codes WHERE code = 'ROLLBACK-PROMO'")
                .query(Long.class).single();
    }

    @Test
    void failedItemSavingRollsBackEntireOrder()
            throws Exception {

        Customer customer = createCustomer();

        transaction().executeWithoutResult(status -> {
            prepareOpenPlace();
        });

        long dish = dishId();

        addItemToCart(customer, dish);

        assertThat(countOrders(customer)).isZero();
        assertThat(countOrderItems(customer)).isZero();
        assertThat(countCartItems(customer)).isEqualTo(1);

        jdbc.sql("""
                INSERT INTO promo_codes (code, discount_type, discount_value, max_uses, created_at)
                VALUES ('ROLLBACK-PROMO', 'FIXED', 0.01, 1, '2026-11-07T12:00:00Z')
                """).update();

        String suffix = UUID.randomUUID()
                .toString()
                .replace("-", "");

        String functionName = "test_fail_item_" + suffix;
        String triggerName = "test_trigger_" + suffix;

        boolean triggerDropped = false;

        try {

            // Создаём функцию, которая вызывает ошибку
            // при вставке позиции заказа.
            jdbc.sql("""
                    CREATE FUNCTION %s()
                    RETURNS trigger
                    LANGUAGE plpgsql
                    AS $$
                    BEGIN
                        IF NEW.order_id IN (
                            SELECT id
                            FROM orders
                            WHERE user_id = %d
                        ) THEN
                            RAISE EXCEPTION
                                'TEST: order item insert failed';
                        END IF;

                        RETURN NEW;
                    END;
                    $$
                    """.formatted(
                            functionName,
                            customer.id()
                    ))
                    .update();

            jdbc.sql("""
                    CREATE TRIGGER %s
                    BEFORE INSERT ON order_items
                    FOR EACH ROW
                    EXECUTE FUNCTION %s()
                    """.formatted(
                            triggerName,
                            functionName
                    ))
                    .update();

            // Проверяем, что ошибка вызвана
            // именно тестовым триггером.
            boolean triggerErrorConfirmed = false;

            try {
                MvcResult result = mvc.perform(
                        post(ORDERS)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + customer.token()
                                )
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"order_type\":\"PICKUP\",\"promo_code\":\"ROLLBACK-PROMO\"}"
                                )
                ).andReturn();

                assertThat(result.getResponse().getStatus())
                        .isEqualTo(500);

                Throwable resolved = result.getResolvedException();

                triggerErrorConfirmed = containsMessage(
                        resolved,
                        "TEST: order item insert failed"
                );

            } catch (Exception exception) {

                triggerErrorConfirmed = containsMessage(
                        exception,
                        "TEST: order item insert failed"
                );

                if (!triggerErrorConfirmed) {
                    throw exception;
                }
            }

            assertThat(triggerErrorConfirmed)
                    .as("Запрос должен упасть именно из-за тестового триггера")
                    .isTrue();

            // После ошибки заказ не должен сохраниться.
            assertThat(countOrders(customer)).isZero();

            // Позиции заказа тоже не должны сохраниться.
            assertThat(countOrderItems(customer)).isZero();

            // Корзина должна остаться без изменений.
            assertThat(countCartItems(customer)).isEqualTo(1);
            assertThat(promoUses()).isZero();

            // Удаляем триггер.
            dropTestTrigger(triggerName, functionName);
            triggerDropped = true;

            // Проверяем, что без триггера
            // тот же заказ успешно оформляется.
            mvc.perform(
                    post(ORDERS)
                            .header(
                                    HttpHeaders.AUTHORIZATION,
                                    "Bearer " + customer.token()
                            )
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(
                                    "{\"order_type\":\"PICKUP\",\"promo_code\":\"ROLLBACK-PROMO\"}"
                            )
            ).andExpect(status().isCreated());

            assertThat(countOrders(customer)).isEqualTo(1);
            assertThat(countOrderItems(customer)).isEqualTo(1);
            assertThat(countCartItems(customer)).isZero();
            assertThat(promoUses()).isEqualTo(1);

        } finally {

            // Удаляем триггер при необходимости.
            if (!triggerDropped) {
                dropTestTrigger(triggerName, functionName);
            }

            // Удаляем тестовые данные.
            transaction().executeWithoutResult(status -> {

                jdbc.sql("""
                        DELETE FROM order_items
                        WHERE order_id IN (
                            SELECT id
                            FROM orders
                            WHERE user_id = :userId
                        )
                        """)
                        .param("userId", customer.id())
                        .update();

                jdbc.sql("""
                        DELETE FROM orders
                        WHERE user_id = :userId
                        """)
                        .param("userId", customer.id())
                        .update();

                jdbc.sql("""
                        DELETE FROM carts
                        WHERE user_id = :userId
                        """)
                        .param("userId", customer.id())
                        .update();

                jdbc.sql("""
                        DELETE FROM users
                        WHERE id = :userId
                        """)
                        .param("userId", customer.id())
                        .update();
            });
        }
    }

    private void dropTestTrigger(
            String triggerName,
            String functionName
    ) {
        jdbc.sql(
                "DROP TRIGGER IF EXISTS " +
                        triggerName +
                        " ON order_items"
        ).update();

        jdbc.sql(
                "DROP FUNCTION IF EXISTS " +
                        functionName +
                        "()"
        ).update();
    }

    private boolean containsMessage(
            Throwable throwable,
            String expected
    ) {
        for (Throwable current = throwable;
             current != null;
             current = current.getCause()) {

            if (current.getMessage() != null &&
                    current.getMessage().contains(expected)) {
                return true;
            }
        }

        return false;
    }
}
