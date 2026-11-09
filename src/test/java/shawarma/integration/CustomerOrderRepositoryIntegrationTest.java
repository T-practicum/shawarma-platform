package shawarma.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import shawarma.customer.order.persistence.CustomerOrderEntity;
import shawarma.customer.order.persistence.CustomerOrderItemRepository;
import shawarma.customer.order.persistence.CustomerOrderRepository;
import shawarma.shared.order.OrderStatus;
import shawarma.support.PostgresTestConfiguration;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles({"persistence-test", "security-test"})
@Import(PostgresTestConfiguration.class)
@Transactional
class CustomerOrderRepositoryIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CustomerOrderRepository orders;

    @Autowired
    private CustomerOrderItemRepository items;

    private static final Instant CREATED =
            Instant.parse("2026-11-08T12:00:00Z");

    @Test
    void returnsOnlyActiveOrdersOfUserNewestFirst() {
        long userId = insertUser();
        long placeId = insertPlace();

        long accepted = insertOrder(
                userId, placeId, OrderStatus.ACCEPTED, CREATED);

        long cooking = insertOrder(
                userId, placeId, OrderStatus.COOKING,
                CREATED.plusSeconds(60));

        long ready = insertOrder(
                userId, placeId, OrderStatus.READY,
                CREATED.plusSeconds(120));

        insertOrder(
                userId, placeId, OrderStatus.COMPLETED,
                CREATED.plusSeconds(180));

        long anotherUser = insertUser();

        insertOrder(
                anotherUser, placeId, OrderStatus.ACCEPTED,
                CREATED.plusSeconds(240));

        List<CustomerOrderEntity> result =
                orders.findByUserIdAndStatusInOrderByCreatedAtDescIdDesc(
                        userId,
                        List.of(
                                OrderStatus.ACCEPTED,
                                OrderStatus.COOKING,
                                OrderStatus.READY
                        )
                );

        assertThat(result)
                .extracting(CustomerOrderEntity::getId)
                .containsExactly(ready, cooking, accepted);
    }

    @Test
    void returnsLatestOrderRegardlessOfStatus() {
        long userId = insertUser();
        long placeId = insertPlace();

        insertOrder(
                userId, placeId, OrderStatus.ACCEPTED, CREATED);

        long latest = insertOrder(
                userId, placeId, OrderStatus.COMPLETED,
                CREATED.plusSeconds(300));

        var result =
                orders.findFirstByUserIdOrderByCreatedAtDescIdDesc(userId);

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().getId()).isEqualTo(latest);
        assertThat(result.orElseThrow().getStatus())
                .isEqualTo(OrderStatus.COMPLETED);
    }

    @Test
    void doesNotReturnAnotherUsersOrder() {
        long firstUser = insertUser();
        long secondUser = insertUser();
        long placeId = insertPlace();

        long orderId = insertOrder(
                firstUser, placeId, OrderStatus.ACCEPTED, CREATED);

        var result = orders.findByIdAndUserId(orderId, secondUser);

        assertThat(result).isEmpty();
    }

    @Test
    void returnsOrderItemsWithSnapshots() {
        long userId = insertUser();
        long placeId = insertPlace();

        long orderId = insertOrder(
                userId, placeId, OrderStatus.ACCEPTED, CREATED);

        jdbc.update("""
                INSERT INTO order_items
                (order_id, menu_item_id, dish_name,
                 base_price, quantity, subtotal, modifiers_snapshot)
                VALUES (?, NULL, 'Шаурма', 250.00, 2, 500.00,
                        CAST(? AS jsonb))
                """,
                orderId,
                """
                [{"type":"ADDON","name":"Соус","price":20.00}]
                """
        );

        var result = items.findByOrderIdOrderByIdAsc(orderId);

        assertThat(result).hasSize(1);

        var snapshot = result.get(0).toSnapshot();

        assertThat(snapshot.dishName()).isEqualTo("Шаурма");
        assertThat(snapshot.quantity()).isEqualTo(2);
        assertThat(snapshot.subtotal())
                .isEqualByComparingTo(new BigDecimal("500.00"));

        assertThat(snapshot.modifiersSnapshot()).hasSize(1);
        assertThat(snapshot.modifiersSnapshot().get(0).name())
                .isEqualTo("Соус");
    }

    private long insertUser() {
        String phone = "+79" +
                java.util.concurrent.ThreadLocalRandom.current()
                        .nextLong(1_000_000_000L, 10_000_000_000L);

        return jdbc.queryForObject("""
            INSERT INTO users (phone, password_hash, name)
            VALUES (?, 'test_hash', 'Тестовый пользователь')
            RETURNING id
            """, Long.class, phone);
    }

    private long insertPlace() {
        return jdbc.queryForObject("""
            INSERT INTO places
            (name, address, status, opening_time, closing_time, created_at)
            VALUES
            ('Тестовая точка', 'Тестовый адрес',
             'CLOSED', '10:00', '22:00', ?)
            RETURNING id
            """,
                Long.class,
                Timestamp.from(CREATED)
        );
    }

    private long insertOrder(
            long userId,
            long placeId,
            OrderStatus status,
            Instant createdAt
    ) {
        return jdbc.queryForObject("""
                INSERT INTO orders
                (user_id, customer_name, place_id, total_amount,
                 status, order_type, created_at,
                 cancelled_at, cancellation_reason)
                VALUES
                (?, 'Тестовый клиент', ?, 500.00,
                 ?, 'PICKUP', ?, ?, ?)
                RETURNING id
                """,
                Long.class,
                userId,
                placeId,
                status.name(),
                Timestamp.from(createdAt),
                status == OrderStatus.CANCELLED
                        ? Timestamp.from(createdAt.plusSeconds(60))
                        : null,
                status == OrderStatus.CANCELLED
                        ? "OUT_OF_STOCK"
                        : null
        );
    }
}
