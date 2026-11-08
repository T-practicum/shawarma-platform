package shawarma.integration;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.core.PostgresDatabase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.ValidationFailedException;
import liquibase.resource.ClassLoaderResourceAccessor;
import liquibase.resource.DirectoryResourceAccessor;
import lombok.RequiredArgsConstructor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.FileSystemUtils;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.persistence.EmployeeRepository;
import shawarma.business.kitchen.persistence.KitchenOrderEntity;
import shawarma.business.kitchen.persistence.KitchenOrderItemRepository;
import shawarma.business.kitchen.persistence.KitchenOrderRepository;
import shawarma.business.menu.persistence.MenuItemEntity;
import shawarma.business.menu.persistence.MenuItemRepository;
import shawarma.business.menu.persistence.ModifierRepository;
import shawarma.business.place.persistence.PlaceRepository;
import shawarma.shared.menu.ModifierType;
import shawarma.shared.order.ModifierSnapshot;
import shawarma.shared.order.OrderStatus;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(LiquibaseAutoConfiguration.class)
@Import(PostgresTestConfiguration.class)
@ActiveProfiles("persistence-test")
@RequiredArgsConstructor(onConstructor_ = @Autowired)
class BusinessPersistenceTest {

	private final EmployeeRepository employees;
	private final PlaceRepository places;
	private final MenuItemRepository menu;
	private final ModifierRepository modifiers;
	private final KitchenOrderRepository orders;
	private final KitchenOrderItemRepository items;
	private final EntityManager entityManager;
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
			assertThat(place.getOpeningTime()).isEqualTo(LocalTime.of(prefix.equals("dev_vuz") ? 9 : 10, 0));
			var dishes = menu.findAllByPlaceIdOrderByIdAsc(place.getId());
			assertThat(dishes).hasSize(3);
			assertThat(dishes).filteredOn(MenuItemEntity::isAvailable).hasSize(1);
			assertThat(dishes).filteredOn(MenuItemEntity::isArchived).hasSize(1);
			assertThat(dishes).filteredOn(dish -> !dish.isAvailable() && !dish.isArchived()).hasSize(1);
			var options = modifiers.findAllByPlaceIdAndMenuItemIds(place.getId(),
					dishes.stream().map(MenuItemEntity::getId).toList());
			assertThat(options).hasSize(3);
			assertThat(options).filteredOn(option -> option.getType() == ModifierType.EXCLUSION)
					.hasSize(1)
					.allSatisfy(option -> assertThat(option.getPrice()).isEqualByComparingTo("0.00"));
			assertThat(options).filteredOn(option -> !option.isAvailable()).hasSize(1);
			assertThat(modifiers.findAllByPlaceIdAndMenuItemIds(otherPlaceId(prefix),
					dishes.stream().map(MenuItemEntity::getId).toList())).isEmpty();
		}
	}

	@Test
	void allFiveDevAccountsHaveUsableArgon2idPasswords() {
		var encoder = new Argon2PasswordEncoder(16, 32, 1, 12288, 3);
		var hashes = jdbc.queryForList("SELECT password_hash FROM employees UNION ALL SELECT password_hash FROM users",
				String.class);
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

		assertThat(orders.findActiveByPlaceId(order.getPlaceId())).extracting(KitchenOrderEntity::getId)
				.containsExactly(cooking, earlierReady, order.getId(), laterReady);
		assertThat(orders.findByIdAndPlaceId(foreignOrder.getId(), order.getPlaceId())).isEmpty();
		assertThat(items.findAllByPlaceIdAndOrderIds(order.getPlaceId(), List.of(order.getId(), foreignOrder.getId())))
				.hasSize(1).allSatisfy(item -> assertThat(item.getOrderId()).isEqualTo(order.getId()));
		assertThat(items.findAllByPlaceIdAndOrderIds(order.getPlaceId(), List.of())).isEmpty();
	}

	@Test
	void readsExactJsonPricesAndKeepsSnapshotsWhenCatalogChanges() {
		var order = seededOrder("dev_vuz");
		var item = items.findAllByPlaceIdAndOrderIds(order.getPlaceId(), List.of(order.getId())).getFirst();
		var snapshot = item.toSnapshot();
		assertThat(snapshot.modifiersSnapshot().getFirst().price()).isEqualTo(new BigDecimal("0.10"));
		assertThat(snapshot.subtotal()).isEqualTo(new BigDecimal("500.20"));

		jdbc.update("UPDATE menu_items SET name = ?, base_price = ? WHERE id = ?",
				"Новое название", new BigDecimal("400.00"), item.getMenuItemId());
		jdbc.update("UPDATE modifiers SET name = ?, price = 1.00 WHERE menu_item_id = ? AND type = 'ADDON'",
				"Новая добавка", item.getMenuItemId());
		entityManager.clear();
		assertThat(items.findAllByPlaceIdAndOrderIds(order.getPlaceId(), List.of(order.getId())).getFirst().toSnapshot())
				.isEqualTo(snapshot);

		var prices = List.of(new ModifierSnapshot(ModifierType.ADDON, "Малая цена", new BigDecimal("0.10")),
				new ModifierSnapshot(ModifierType.ADDON, "Предельная цена", new BigDecimal("99999999.99")));
		String json = JsonMapper.builder().build().writeValueAsString(prices);
		jdbc.update("UPDATE order_items SET modifiers_snapshot = CAST(? AS jsonb) WHERE id = ?", json, item.getId());
		entityManager.clear();
		assertThat(items.findAllByPlaceIdAndOrderIds(order.getPlaceId(), List.of(order.getId())).getFirst().getModifiersSnapshot())
				.isEqualTo(prices);
		assertThat(jdbc.queryForObject("SELECT jsonb_typeof(modifiers_snapshot->0->'price') FROM order_items WHERE id = ?",
				String.class, item.getId())).isEqualTo("number");

		var plainOrder = seededOrder("dev_hub");
		assertThat(items.findAllByPlaceIdAndOrderIds(plainOrder.getPlaceId(), List.of(plainOrder.getId()))
				.getFirst().toSnapshot().modifiersSnapshot()).isNull();
	}

	@Test
	void kitchenEntitiesDoNotFlushChanges() {
		var order = seededOrder("dev_vuz");
		var item = items.findAllByPlaceIdAndOrderIds(order.getPlaceId(), List.of(order.getId())).getFirst();
		var snapshot = item.toSnapshot();
		assertThatThrownBy(() -> item.getModifiersSnapshot().clear()).isInstanceOf(UnsupportedOperationException.class);

		ReflectionTestUtils.setField(order, "customerName", "Изменённое имя");
		ReflectionTestUtils.setField(order, "status", OrderStatus.COMPLETED);
		ReflectionTestUtils.setField(item, "dishName", "Изменённое блюдо");
		ReflectionTestUtils.setField(item, "modifiersSnapshot", List.of());
		entityManager.flush();
		entityManager.clear();

		var reloaded = orders.findByIdAndPlaceId(order.getId(), order.getPlaceId()).orElseThrow();
		assertThat(reloaded.getStatus()).isEqualTo(OrderStatus.ACCEPTED);
		assertThat(reloaded.getCustomerName()).isEqualTo("Тестовый клиент");
		assertThat(items.findAllByPlaceIdAndOrderIds(order.getPlaceId(), List.of(order.getId())).getFirst().toSnapshot())
				.isEqualTo(snapshot);
	}

	@Test
	void changedAppliedSqlIsRejectedByLiquibaseChecksum() throws Exception {
		String schema = "checksums_" + UUID.randomUUID().toString().replace("-", "");
		var resources = Files.createTempDirectory("shawarma-checksums-");
		String changelog = "db/changelog/changes/001-initial-schema.sql";
		try {
			var sql = resources.resolve(changelog);
			Files.createDirectories(sql.getParent());
			try (var original = getClass().getClassLoader().getResourceAsStream(changelog)) {
				if (original == null) {
					throw new IllegalStateException("Initial migration resource is missing");
				}
				Files.copy(original, sql);
			}
			try (var connection = DriverManager.getConnection(connectionDetails.getJdbcUrl(),
					connectionDetails.getUsername(), connectionDetails.getPassword());
				 var statement = connection.createStatement();
				 var accessor = new DirectoryResourceAccessor(resources)) {
				// Отдельная схема хранит настоящую историю Liquibase, не затрагивая фикстуры тестов.
				statement.execute("CREATE SCHEMA " + schema);
				try {
					connection.setSchema(schema);
					var database = new PostgresDatabase();
					database.setConnection(new JdbcConnection(connection));
					database.setDefaultSchemaName(schema);
					database.setLiquibaseSchemaName(schema);
					new Liquibase(changelog, accessor, database).update(new Contexts(), new LabelExpression());
					new Liquibase(changelog, accessor, database).validate();

					// Меняем SQL уже применённого changeset только во временной копии.
					String originalSql = Files.readString(sql);
					String changedSql = originalSql.replaceFirst("name VARCHAR\\(150\\)", "name VARCHAR(151)");
					assertThat(changedSql).isNotEqualTo(originalSql);
					Files.writeString(sql, changedSql);
					// Новый экземпляр заново читает файл. API Liquibase оборачивает причину в ошибку команды.
					assertThatThrownBy(() -> new Liquibase(changelog, accessor, database).validate())
							.hasRootCauseInstanceOf(ValidationFailedException.class)
							.hasMessageContaining("check sum");
				} finally {
					connection.setSchema("public");
					statement.execute("DROP SCHEMA " + schema + " CASCADE");
				}
			}
		} finally {
			// Убираем изменённый SQL даже при падении проверки или недоступной БД.
			FileSystemUtils.deleteRecursively(resources);
		}
	}

	@Test
	void devFixturesRequireExplicitContextAndRunOnce() throws Exception {
		String schema = "fixtures_" + UUID.randomUUID().toString().replace("-", "");
		try (var connection = DriverManager.getConnection(connectionDetails.getJdbcUrl(),
				connectionDetails.getUsername(), connectionDetails.getPassword());
			 var statement = connection.createStatement()) {
			statement.execute("CREATE SCHEMA " + schema);
			try {
				connection.setSchema(schema);
				var database = new PostgresDatabase();
				database.setConnection(new JdbcConnection(connection));
				database.setDefaultSchemaName(schema);
				database.setLiquibaseSchemaName(schema);
				var liquibase = new Liquibase("db/changelog/db.changelog-master.yaml", new ClassLoaderResourceAccessor(), database);
				liquibase.update(new Contexts(), new LabelExpression());
				assertCounts(statement, 0, 0, 0, 0, 0, 0, 0);
				liquibase.update(new Contexts("dev"), new LabelExpression());
				assertCounts(statement, 2, 4, 6, 6, 1, 2, 2);
				statement.execute("UPDATE menu_items SET name = 'Изменено разработчиком'");
				liquibase.update(new Contexts("dev"), new LabelExpression());
				assertCounts(statement, 2, 4, 6, 6, 1, 2, 2);
				try (var result = statement.executeQuery("SELECT count(*) FROM menu_items WHERE name = 'Изменено разработчиком'")) {
					result.next();
					assertThat(result.getInt(1)).isEqualTo(6);
				}
			} finally {
				connection.setSchema("public");
				statement.execute("DROP SCHEMA " + schema + " CASCADE");
			}
		}
	}

	private KitchenOrderEntity seededOrder(String prefix) {
		Long placeId = employees.findByUsername(prefix + "_cook").orElseThrow().getPlaceId();
		return orders.findActiveByPlaceId(placeId).getFirst();
	}

	private Long otherPlaceId(String prefix) {
		String other = prefix.equals("dev_vuz") ? "dev_hub" : "dev_vuz";
		return employees.findByUsername(other + "_cook").orElseThrow().getPlaceId();
	}

	private Long insertOrder(KitchenOrderEntity source, String status, String createdAt) {
		return jdbc.queryForObject("""
				INSERT INTO orders (user_id, customer_name, place_id, total_amount, status, created_at,
				                    cooking_started_at, ready_at, completed_at, cancelled_at, cancellation_reason)
				VALUES (?, ?, ?, 250.00, ?, ?, ?, ?, ?, ?, ?) RETURNING id
				""", Long.class, source.getUserId(), source.getCustomerName(), source.getPlaceId(), status,
				OffsetDateTime.parse(createdAt),
				List.of("COOKING", "READY", "COMPLETED").contains(status) ? OffsetDateTime.parse(createdAt) : null,
				List.of("READY", "COMPLETED").contains(status) ? OffsetDateTime.parse(createdAt) : null,
				status.equals("COMPLETED") ? OffsetDateTime.parse(createdAt) : null,
				status.equals("CANCELLED") ? OffsetDateTime.parse(createdAt) : null,
				status.equals("CANCELLED") ? "CLIENT_CANCELLED" : null);
	}

	private void assertCounts(java.sql.Statement statement, int... counts) throws Exception {
		var tables = List.of("places", "employees", "menu_items", "modifiers", "users", "orders", "order_items");
		for (int i = 0; i < tables.size(); i++) {
			try (var result = statement.executeQuery("SELECT count(*) FROM " + tables.get(i))) {
				result.next();
				assertThat(result.getInt(1)).as(tables.get(i)).isEqualTo(counts[i]);
			}
		}
	}
}
