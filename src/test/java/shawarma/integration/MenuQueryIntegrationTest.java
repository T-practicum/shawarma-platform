package shawarma.integration;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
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
import shawarma.business.menu.application.MenuQueryService;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.support.PostgresTestConfiguration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import(PostgresTestConfiguration.class)
@Transactional
class MenuQueryIntegrationTest {

	@Autowired private MockMvc mvc;
	@Autowired private JdbcTemplate jdbc;
	@Autowired private JwtTokenIssuer tokens;
	@Autowired private MenuQueryService service;

	@Test
	void returnsFullMenuWithModifiersOfEachDishEvenWhenPlaceIsClosed() throws Exception {
		long own = insertPlace();
		long shawarma = jdbc.queryForObject("""
				INSERT INTO menu_items (place_id, name, description, base_price, category, is_available, is_archived, cooking_time)
				VALUES (?, 'Шаурма классическая', 'Курица и овощи', 250.00, 'SHAWARMA', true, false, 10) RETURNING id
				""", Long.class, own);
		long drink = jdbc.queryForObject("""
				INSERT INTO menu_items (place_id, name, description, base_price, category, is_available, is_archived, cooking_time)
				VALUES (?, 'Морс', 'Ягодный напиток', 80.00, 'DRINKS', false, false, 1) RETURNING id
				""", Long.class, own);
		long archived = jdbc.queryForObject("""
				INSERT INTO menu_items (place_id, name, description, base_price, category, is_available, is_archived, cooking_time)
				VALUES (?, 'Старая закуска', NULL, 99999999.99, 'SNACKS', true, true, 5) RETURNING id
				""", Long.class, own);
		long sauce = insertModifier(shawarma, "Соус", "0.10", "ADDON", true);
		long exclusion = insertModifier(shawarma, "Без лука", "0.00", "EXCLUSION", true);
		long cheese = insertModifier(shawarma, "Сыр", "30.00", "ADDON", false);
		long archivedModifier = insertModifier(archived, "Соус к закуске", "1.25", "ADDON", true);
		long foreignDish = jdbc.queryForObject("""
				INSERT INTO menu_items (place_id, name, base_price, category, cooking_time)
				VALUES (?, 'Чужое блюдо', 100.00, 'SNACKS', 1) RETURNING id
				""", Long.class, insertPlace());
		insertModifier(foreignDish, "Чужой соус", "10.00", "ADDON", true);

		String expected = """
				[
				  {
				    "id": %d, "place_id": %d, "name": "Шаурма классическая", "description": "Курица и овощи",
				    "base_price": 250.00, "category": "SHAWARMA", "is_available": true, "is_archived": false,
				    "cooking_time": 10, "modifiers": [
				      {"id": %d, "name": "Соус", "price": 0.10, "type": "ADDON", "is_available": true},
				      {"id": %d, "name": "Без лука", "price": 0.00, "type": "EXCLUSION", "is_available": true},
				      {"id": %d, "name": "Сыр", "price": 30.00, "type": "ADDON", "is_available": false}
				    ]
				  },
				  {
				    "id": %d, "place_id": %d, "name": "Морс", "description": "Ягодный напиток",
				    "base_price": 80.00, "category": "DRINKS", "is_available": false, "is_archived": false,
				    "cooking_time": 1, "modifiers": []
				  },
				  {
				    "id": %d, "place_id": %d, "name": "Старая закуска", "description": null,
				    "base_price": 99999999.99, "category": "SNACKS", "is_available": true, "is_archived": true,
				    "cooking_time": 5, "modifiers": [
				      {"id": %d, "name": "Соус к закуске", "price": 1.25, "type": "ADDON", "is_available": true}
				    ]
				  }
				]
				""".formatted(shawarma, own, sauce, exclusion, cheese, drink, own, archived, own, archivedModifier);
		mvc.perform(menuRequest(own, own)).andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(content().json(expected, JsonCompareMode.STRICT));
	}

	@Test
	void existingPlaceWithoutDishesReturnsEmptyArray() throws Exception {
		long emptyPlace = insertPlace();
		mvc.perform(menuRequest(emptyPlace, emptyPlace)).andExpect(status().isOk())
				.andExpect(content().json("[]", JsonCompareMode.STRICT));
	}

	@Test
	void checksAccessBeforeReportingMissingPlace() throws Exception {
		mvc.perform(menuRequest(Long.MAX_VALUE, insertPlace())).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
		mvc.perform(menuRequest(Long.MAX_VALUE, Long.MAX_VALUE)).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
	}

	@Test
	void serviceRejectsCookEvenWithoutHttpFilters() {
		long own = insertPlace();
		var principal = new EmployeePrincipal(1L, EmployeeRole.COOK, own, "Повар");
		var authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null,
				List.of(new SimpleGrantedAuthority("ROLE_COOK")));
		SecurityContextHolder.getContext().setAuthentication(authentication);
		try {
			assertThatThrownBy(() -> service.getMenu(own)).isInstanceOf(AccessDeniedException.class);
		} finally {
			SecurityContextHolder.clearContext();
		}
	}

	private long insertPlace() {
		return jdbc.queryForObject("""
				INSERT INTO places (name, address, status, opening_time, closing_time)
				VALUES ('Тестовая точка', 'Тестовый адрес', 'CLOSED', '10:00', '22:00') RETURNING id
				""", Long.class);
	}

	private long insertModifier(long itemId, String name, String price, String type, boolean available) {
		return jdbc.queryForObject("""
				INSERT INTO modifiers (menu_item_id, name, price, type, is_available)
				VALUES (?, ?, ?, ?, ?) RETURNING id
				""", Long.class, itemId, name, new BigDecimal(price), type, available);
	}

	private MockHttpServletRequestBuilder menuRequest(long requestedPlace, long managerPlace) {
		String token = tokens.issue("manager", Map.of("employee_id", 1L, "role", "MANAGER",
				"place_id", managerPlace, "full_name", "Менеджер"));
		return get("/api/v1/business/places/{id}/menu", requestedPlace)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
	}
}
