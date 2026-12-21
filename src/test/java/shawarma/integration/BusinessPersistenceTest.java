package shawarma.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import lombok.RequiredArgsConstructor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.persistence.EmployeeRepository;
import shawarma.business.kitchen.persistence.KitchenOrderItemRepository;
import shawarma.business.kitchen.persistence.KitchenOrderRepository;
import shawarma.business.kitchen.persistence.KitchenOrderRepository.OrderRow;
import shawarma.business.menu.persistence.MenuItemEntity;
import shawarma.business.menu.persistence.MenuItemRepository;
import shawarma.business.menu.persistence.ModifierRepository;
import shawarma.business.place.persistence.PlaceRepository;
import shawarma.common.config.TimeConfiguration;
import shawarma.shared.menu.ModifierType;
import shawarma.shared.order.ModifierSnapshot;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.json.JsonMapper;

@DataJpaTest(showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration({
    LiquibaseAutoConfiguration.class,
    JdbcClientAutoConfiguration.class,
    JacksonAutoConfiguration.class
})
@Import({
    PostgresTestConfiguration.class,
    TimeConfiguration.class,
    KitchenOrderRepository.class,
    KitchenOrderItemRepository.class
})
@ActiveProfiles("persistence-test")
@RequiredArgsConstructor(onConstructor_ = @Autowired)
class BusinessPersistenceTest {

    private final EmployeeRepository employees;
    private final PlaceRepository places;
    private final MenuItemRepository menu;
    private final ModifierRepository modifiers;
    private final KitchenOrderRepository orders;
    private final KitchenOrderItemRepository items;
    private final JdbcTemplate jdbc;
    private final JdbcConnectionDetails connectionDetails;

    @Test
    void readsEmployeesPlacesAndFullMenu() {
        for (String prefix : List.of("dev_vuz", "dev_hub")) {
            var cook = employees.findByUsername(prefix + "_cook").orElseThrow();
            var manager = employees.findByUsername(prefix + "_manager").orElseThrow();
            assertThat(cook.getRole()).isEqualTo(EmployeeRole.COOK);
            assertThat(manager.getRole()).isEqualTo(EmployeeRole.MANAGER);
            assertThat(manager.getPlaceId()).isEqualTo(cook.getPlaceId());
            assertThat(cook.isActive()).isTrue();
            assertThat(cook.getPasswordHash()).startsWith("$argon2id$v=19$m=12288,t=3,p=1$");
            assertThat(cook.getCreatedAt()).isEqualTo(Instant.parse("2026-01-15T07:00:00Z"));

            var place = places.findById(cook.getPlaceId()).orElseThrow();
            assertThat(place.getOpeningTime()).isEqualTo(LocalTime.of("dev_vuz".equals(prefix) ? 9 : 10, 0));
            var dishes = menu.findAllByPlaceIdOrderByIdAsc(place.getId());
            assertThat(dishes).hasSize(3);
            assertThat(dishes).filteredOn(MenuItemEntity::isAvailable).hasSize(1);
            assertThat(dishes).filteredOn(MenuItemEntity::isArchived).hasSize(1);
            assertThat(dishes)
                    .filteredOn(dish -> !dish.isAvailable() && !dish.isArchived())
                    .hasSize(1);
            var options = modifiers.findAllByPlaceIdAndMenuItemIds(
                    place.getId(), dishes.stream().map(MenuItemEntity::getId).toList());
            assertThat(options).hasSize(3);
            assertThat(options)
                    .filteredOn(option -> option.getType() == ModifierType.EXCLUSION)
                    .hasSize(1)
                    .allSatisfy(option -> assertThat(option.getPrice()).isEqualByComparingTo("0.00"));
            assertThat(options).filteredOn(option -> !option.isAvailable()).hasSize(1);
            assertThat(modifiers.findAllByPlaceIdAndMenuItemIds(
                            otherPlaceId(prefix),
                            dishes.stream().map(MenuItemEntity::getId).toList()))
                    .isEmpty();
        }
    }

    @Test
    void allFiveDevAccountsHaveUsableArgon2idPasswords() {
        var encoder = new Argon2PasswordEncoder(16, 32, 1, 12288, 3);
        var hashes = jdbc.queryForList(
                "SELECT password_hash FROM employees UNION ALL SELECT password_hash FROM users", String.class);
        assertThat(hashes).hasSize(5).allSatisfy(hash -> {
            assertThat(hash).startsWith("$argon2id$v=19$m=12288,t=3,p=1$");
            assertThat(encoder.matches("shawarma-dev", hash)).isTrue();
        });
    }

    @Test
    void kitchenFiltersByPlaceAndActiveStatusAndSortsOldestFirst() {
        var order = seededOrder("dev_vuz");
        var foreignOrder = seededOrder("dev_hub");
        Long laterReady = insertOrder(order, "READY", "2026-01-15T09:00:00Z");
        Long cooking = insertOrder(order, "COOKING", "2026-01-15T07:00:00Z");
        Long earlierReady = insertOrder(order, "READY", "2026-01-15T07:00:00Z");
        insertOrder(order, "CREATED", "2026-01-15T06:00:00Z");
        insertOrder(order, "COMPLETED", "2026-01-15T06:00:00Z");
        insertOrder(order, "CANCELLED", "2026-01-15T06:00:00Z");

        assertThat(orders.findActiveByPlaceId(order.placeId()))
                .extracting(OrderRow::id)
                .containsExactly(cooking, earlierReady, order.id(), laterReady);
        assertThat(orders.findByIdAndPlaceId(foreignOrder.id(), order.placeId()))
                .isEmpty();
        assertThat(items.findAllByPlaceIdAndOrderIds(order.placeId(), List.of(order.id(), foreignOrder.id())))
                .hasSize(1)
                .allSatisfy(item -> assertThat(item.orderId()).isEqualTo(order.id()));
        assertThat(items.findAllByPlaceIdAndOrderIds(order.placeId(), List.of()))
                .isEmpty();
    }

    @Test
    void readsExactJsonPricesAndKeepsSnapshotsWhenCatalogChanges() {
        var order = seededOrder("dev_vuz");
        var snapshot = items.findAllByPlaceIdAndOrderIds(order.placeId(), List.of(order.id()))
                .getFirst()
                .snapshot();
        assertThat(snapshot.modifiersSnapshot().getFirst().price()).isEqualTo(new BigDecimal("0.10"));
        assertThat(snapshot.subtotal()).isEqualTo(new BigDecimal("500.20"));
        assertThatThrownBy(() -> snapshot.modifiersSnapshot().clear())
                .isInstanceOf(UnsupportedOperationException.class);

        jdbc.update(
                "UPDATE menu_items SET name = ?, base_price = ? WHERE id = ?",
                "Новое название",
                new BigDecimal("400.00"),
                snapshot.menuItemId());
        jdbc.update(
                "UPDATE modifiers SET name = ?, price = 1.00 WHERE menu_item_id = ? AND type = 'ADDON'",
                "Новая добавка",
                snapshot.menuItemId());
        assertThat(items.findAllByPlaceIdAndOrderIds(order.placeId(), List.of(order.id()))
                        .getFirst()
                        .snapshot())
                .isEqualTo(snapshot);

        var prices = List.of(
                new ModifierSnapshot(ModifierType.ADDON, "Малая цена", new BigDecimal("0.10")),
                new ModifierSnapshot(ModifierType.ADDON, "Предельная цена", new BigDecimal("99999999.99")));
        String json = JsonMapper.builder().build().writeValueAsString(prices);
        jdbc.update(
                "UPDATE order_items SET modifiers_snapshot = CAST(? AS jsonb) WHERE order_id = ?", json, order.id());
        assertThat(items.findAllByPlaceIdAndOrderIds(order.placeId(), List.of(order.id()))
                        .getFirst()
                        .snapshot()
                        .modifiersSnapshot())
                .isEqualTo(prices);
        assertThat(jdbc.queryForObject(
                        "SELECT jsonb_typeof(modifiers_snapshot->0->'price') FROM order_items WHERE order_id = ?",
                        String.class,
                        order.id()))
                .isEqualTo("number");

        var plainOrder = seededOrder("dev_hub");
        assertThat(items.findAllByPlaceIdAndOrderIds(plainOrder.placeId(), List.of(plainOrder.id()))
                        .getFirst()
                        .snapshot()
                        .modifiersSnapshot())
                .isNull();
    }

    @Test
    void devFixturesRequireExplicitContextAndRunOnce() throws Exception {
        String schema = "fixtures_" + UUID.randomUUID().toString().replace("-", "");
        try (var schemaConnection = openConnection();
                var schemaStatement = schemaConnection.createStatement()) {
            schemaStatement.execute("CREATE SCHEMA " + schema);
            try (var connection = openConnection()) {
                connection.setSchema(schema);
                try (var resources = new ClassLoaderResourceAccessor();
                        var liquibase = new Liquibase(
                                "db/changelog/db.changelog-master.yaml", resources, new JdbcConnection(connection));
                        var statement = connection.createStatement()) {
                    liquibase.getDatabase().setDefaultSchemaName(schema);
                    liquibase.getDatabase().setLiquibaseSchemaName(schema);
                    liquibase.update(new Contexts(), new LabelExpression());
                    assertCounts(statement, 0, 0, 0, 0, 0, 0, 0);
                    liquibase.update(new Contexts("dev"), new LabelExpression());
                    assertCounts(statement, 2, 4, 6, 6, 1, 2, 2);
                    statement.execute("UPDATE menu_items SET name = 'Изменено разработчиком'");
                    liquibase.update(new Contexts("dev"), new LabelExpression());
                    assertCounts(statement, 2, 4, 6, 6, 1, 2, 2);
                    assertThat(queryCount(
                                    statement, "SELECT count(*) FROM menu_items WHERE name = 'Изменено разработчиком'"))
                            .isEqualTo(6);
                }
            } finally {
                schemaStatement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }

    private Connection openConnection() throws SQLException {
        return DriverManager.getConnection(
                connectionDetails.getJdbcUrl(), connectionDetails.getUsername(), connectionDetails.getPassword());
    }

    private OrderRow seededOrder(String prefix) {
        Long placeId = employees.findByUsername(prefix + "_cook").orElseThrow().getPlaceId();
        return orders.findActiveByPlaceId(placeId).getFirst();
    }

    private Long otherPlaceId(String prefix) {
        String other = "dev_vuz".equals(prefix) ? "dev_hub" : "dev_vuz";
        return employees.findByUsername(other + "_cook").orElseThrow().getPlaceId();
    }

    private Long insertOrder(OrderRow source, String status, String createdAt) {
        return jdbc.queryForObject(
                """
				INSERT INTO orders (user_id, customer_name, place_id, total_amount, status, created_at,
				                    cooking_started_at, ready_at, completed_at, cancelled_at, cancellation_reason)
				SELECT user_id, customer_name, place_id, 250.00, ?, ?, ?, ?, ?, ?, ? FROM orders WHERE id = ?
				RETURNING id
				""",
                Long.class,
                status,
                OffsetDateTime.parse(createdAt),
                List.of("COOKING", "READY", "COMPLETED").contains(status) ? OffsetDateTime.parse(createdAt) : null,
                List.of("READY", "COMPLETED").contains(status) ? OffsetDateTime.parse(createdAt) : null,
                "COMPLETED".equals(status) ? OffsetDateTime.parse(createdAt) : null,
                "CANCELLED".equals(status) ? OffsetDateTime.parse(createdAt) : null,
                "CANCELLED".equals(status) ? "CLIENT_CANCELLED" : null,
                source.id());
    }

    private void assertCounts(Statement statement, int... counts) throws SQLException {
        var tables = List.of("places", "employees", "menu_items", "modifiers", "users", "orders", "order_items");
        for (int i = 0; i < tables.size(); i++) {
            String table = tables.get(i);
            assertThat(queryCount(statement, "SELECT count(*) FROM " + table))
                    .as(table)
                    .isEqualTo(counts[i]);
        }
    }

    private static int queryCount(Statement statement, String sql) throws SQLException {
        try (var result = statement.executeQuery(sql)) {
            if (!result.next()) {
                throw new AssertionError("Запрос подсчёта не вернул строку: " + sql);
            }
            return result.getInt(1);
        }
    }
}
