package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.security.EmployeePrincipal;
import shawarma.business.menu.application.MenuQueryService;
import shawarma.business.menu.application.StopListService;
import shawarma.business.menu.persistence.ModifierRepository;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.support.PostgresTestConfiguration;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import(PostgresTestConfiguration.class)
@Transactional
class MenuQueryIntegrationTest {

    private static final String ADDON_TYPE = "ADDON";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtTokenIssuer tokens;

    @Autowired
    private MenuQueryService service;

    @Autowired
    private StopListService stopList;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    private ModifierRepository modifiers;

    @Test
    void returnsFullMenuWithModifiersOfEachDishEvenWhenPlaceIsClosed() throws Exception {
        long own = insertPlace();
        long shawarma = requireNonNull(jdbc.queryForObject("""
				INSERT INTO menu_items (place_id, name, description, base_price, category, is_available, is_archived, cooking_time)
				VALUES (?, 'Шаурма классическая', 'Курица и овощи', 250.00, 'SHAWARMA', true, false, 10) RETURNING id
				""", Long.class, own));
        long drink = requireNonNull(jdbc.queryForObject("""
				INSERT INTO menu_items (place_id, name, description, base_price, category, is_available, is_archived, cooking_time)
				VALUES (?, 'Морс', 'Ягодный напиток', 80.00, 'DRINKS', false, false, 1) RETURNING id
				""", Long.class, own));
        long archived = requireNonNull(jdbc.queryForObject("""
				INSERT INTO menu_items (place_id, name, description, base_price, category, is_available, is_archived, cooking_time)
				VALUES (?, 'Старая закуска', NULL, 99999999.99, 'SNACKS', true, true, 5) RETURNING id
				""", Long.class, own));
        long sauce = insertModifier(shawarma, "Соус", "0.10", ADDON_TYPE, true);
        long exclusion = insertModifier(shawarma, "Без лука", "0.00", "EXCLUSION", true);
        long cheese = insertModifier(shawarma, "Сыр", "30.00", ADDON_TYPE, false);
        long archivedModifier = insertModifier(archived, "Соус к закуске", "1.25", ADDON_TYPE, true);
        long foreignDish = requireNonNull(jdbc.queryForObject("""
				INSERT INTO menu_items (place_id, name, base_price, category, cooking_time)
				VALUES (?, 'Чужое блюдо', 100.00, 'SNACKS', 1) RETURNING id
				""", Long.class, insertPlace()));
        insertModifier(foreignDish, "Чужой соус", "10.00", ADDON_TYPE, true);

        String expected =
                """
				[
				  {
				    "id": %d, "place_id": %d, "name": "Шаурма классическая", "description": "Курица и овощи",
				    "base_price": 250.00, "category": "SHAWARMA", "is_available": true, "is_archived": false,
				    "cooking_time": 10, "photo": null, "modifiers": [
				      {"id": %d, "name": "Соус", "price": 0.10, "type": "ADDON", "is_available": true},
				      {"id": %d, "name": "Без лука", "price": 0.00, "type": "EXCLUSION", "is_available": true},
				      {"id": %d, "name": "Сыр", "price": 30.00, "type": "ADDON", "is_available": false}
				    ]
				  },
				  {
				    "id": %d, "place_id": %d, "name": "Морс", "description": "Ягодный напиток",
				    "base_price": 80.00, "category": "DRINKS", "is_available": false, "is_archived": false,
				    "cooking_time": 1, "photo": null, "modifiers": []
				  },
				  {
				    "id": %d, "place_id": %d, "name": "Старая закуска", "description": null,
				    "base_price": 99999999.99, "category": "SNACKS", "is_available": true, "is_archived": true,
				    "cooking_time": 5, "photo": null, "modifiers": [
				      {"id": %d, "name": "Соус к закуске", "price": 1.25, "type": "ADDON", "is_available": true}
				    ]
				  }
				]
				""".formatted(shawarma, own, sauce, exclusion, cheese, drink, own, archived, own, archivedModifier);
        mvc.perform(menuRequest(own, own))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json(expected, JsonCompareMode.STRICT));
    }

    @Test
    void existingPlaceWithoutDishesReturnsEmptyArray() throws Exception {
        long emptyPlace = insertPlace();
        mvc.perform(menuRequest(emptyPlace, emptyPlace))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @EnumSource(EmployeeRole.class)
    void stopListReturnsAvailabilityWithoutArchivedOrForeignItems(EmployeeRole role) throws Exception {
        long own = insertPlace();
        long available = insertDish(own, "Шаурма", true, false);
        long unavailable = insertDish(own, "Морс", false, false);
        long archived = insertDish(own, "Архивное блюдо", false, true);
        long foreign = insertDish(insertPlace(), "Чужое блюдо", true, false);
        long sauce = insertModifier(available, "Соус", "10.00", ADDON_TYPE, true);
        long cheese = insertModifier(available, "Сыр", "30.00", ADDON_TYPE, false);
        long exclusion = insertModifier(unavailable, "Без сахара", "0.00", "EXCLUSION", true);
        insertModifier(archived, "Архивный соус", "10.00", ADDON_TYPE, false);
        insertModifier(foreign, "Чужой соус", "10.00", ADDON_TYPE, true);

        mvc.perform(stopListRequest(own, own, role))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$[*].id", contains((int) available, (int) unavailable)))
                .andExpect(jsonPath("$[*].place_id", contains((int) own, (int) own)))
                .andExpect(jsonPath("$[*].name", contains("Шаурма", "Морс")))
                .andExpect(jsonPath("$[*].is_available", contains(true, false)))
                .andExpect(jsonPath("$[*].is_archived", contains(false, false)))
                .andExpect(jsonPath("$[0].modifiers[*].id", contains((int) sauce, (int) cheese)))
                .andExpect(jsonPath("$[0].modifiers[*].name", contains("Соус", "Сыр")))
                .andExpect(jsonPath("$[0].modifiers[*].is_available", contains(true, false)))
                .andExpect(jsonPath("$[1].modifiers[0].id").value(exclusion))
                .andExpect(jsonPath("$[1].modifiers[0].type").value("EXCLUSION"))
                .andExpect(jsonPath("$[1].modifiers[0].is_available").value(true));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void stopListUsesOneSnapshotWhenBatchUpdateCommitsBetweenQueries() throws Exception {
        long own = insertPlace();
        try {
            long item = insertDish(own, "Шаурма", true, false);
            long modifier = insertModifier(item, "Соус", "10.00", ADDON_TYPE, true);
            var writer = new TransactionTemplate(transactionManager);
            writer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            var query = mockingDetails(modifiers).getMockCreationSettings().getDefaultAnswer();
            doAnswer(invocation -> {
                        // Блюдо уже прочитано; пакет коммитится на другом соединении до чтения модификаторов.
                        writer.executeWithoutResult(transaction -> stopList.update(
                                own,
                                List.of(
                                        new StopListService.Change(item, StopListService.ItemType.MENU_ITEM, false),
                                        new StopListService.Change(
                                                modifier, StopListService.ItemType.MODIFIER, false))));
                        return query.answer(invocation);
                    })
                    .doAnswer(query)
                    .when(modifiers)
                    .findAllByPlaceIdAndMenuItemIds(eq(own), anyList());

            mvc.perform(stopListRequest(own, own, EmployeeRole.COOK))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].is_available").value(true))
                    .andExpect(jsonPath("$[0].modifiers[0].is_available").value(true));
            assertThat(jdbc.queryForObject("SELECT is_available FROM menu_items WHERE id = ?", Boolean.class, item))
                    .isFalse();
            assertThat(jdbc.queryForObject("SELECT is_available FROM modifiers WHERE id = ?", Boolean.class, modifier))
                    .isFalse();
            mvc.perform(stopListRequest(own, own, EmployeeRole.COOK))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].is_available").value(false))
                    .andExpect(jsonPath("$[0].modifiers[0].is_available").value(false));
        } finally {
            jdbc.update("DELETE FROM menu_items WHERE place_id = ?", own);
            jdbc.update("DELETE FROM places WHERE id = ?", own);
        }
    }

    @Test
    void stopListIsEmptyWhenPlaceHasNoNonArchivedDishes() throws Exception {
        long own = insertPlace();
        mvc.perform(stopListRequest(own, own, EmployeeRole.COOK))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
        long archived = insertDish(own, "Архивное блюдо", true, true);
        insertModifier(archived, "Соус", "10.00", ADDON_TYPE, true);
        mvc.perform(stopListRequest(own, own, EmployeeRole.COOK))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @EnumSource(EmployeeRole.class)
    void stopListChecksAccessBeforeReportingMissingPlace(EmployeeRole role) throws Exception {
        long own = insertPlace();
        mvc.perform(stopListRequest(insertPlace(), own, role))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(stopListRequest(Long.MAX_VALUE, own, role))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(stopListRequest(Long.MAX_VALUE, Long.MAX_VALUE, role))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void stopListServiceChecksRoleAndPlaceWithoutHttpFilters() {
        long own = insertPlace();
        try {
            SecurityContextHolder.getContext()
                    .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            "customer", null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
            assertThatThrownBy(() -> service.getStopList(own)).isInstanceOf(AccessDeniedException.class);
            var employee = new EmployeePrincipal(1L, EmployeeRole.COOK, own, "Повар");
            SecurityContextHolder.getContext()
                    .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            employee, null, List.of(new SimpleGrantedAuthority("ROLE_COOK"))));
            assertThatThrownBy(() -> service.getStopList(own + 1)).isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void checksAccessBeforeReportingMissingPlace() throws Exception {
        mvc.perform(menuRequest(Long.MAX_VALUE, insertPlace()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(menuRequest(Long.MAX_VALUE, Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void serviceRejectsCookEvenWithoutHttpFilters() {
        long own = insertPlace();
        var principal = new EmployeePrincipal(1L, EmployeeRole.COOK, own, "Повар");
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_COOK")));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            assertThatThrownBy(() -> service.getMenu(own)).isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private long insertPlace() {
        return requireNonNull(jdbc.queryForObject("""
				INSERT INTO places (name, address, status, opening_time, closing_time)
				VALUES ('Тестовая точка', 'Тестовый адрес', 'CLOSED', '10:00', '22:00') RETURNING id
				""", Long.class));
    }

    private long insertDish(long placeId, String name, boolean available, boolean archived) {
        return requireNonNull(jdbc.queryForObject("""
				INSERT INTO menu_items (place_id, name, base_price, category, is_available, is_archived, cooking_time)
				VALUES (?, ?, 100.00, 'SNACKS', ?, ?, 1) RETURNING id
				""", Long.class, placeId, name, available, archived));
    }

    private MockHttpServletRequestBuilder stopListRequest(long requestedPlace, long employeePlace, EmployeeRole role) {
        String token = tokens.issue(
                "employee",
                Map.of("employee_id", 1L, "role", role.name(), "place_id", employeePlace, "full_name", "Сотрудник"));
        return get("/api/v1/business/places/{id}/stop-list", requestedPlace)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private long insertModifier(long itemId, String name, String price, String type, boolean available) {
        return requireNonNull(
                jdbc.queryForObject("""
				INSERT INTO modifiers (menu_item_id, name, price, type, is_available)
				VALUES (?, ?, ?, ?, ?) RETURNING id
				""", Long.class, itemId, name, new BigDecimal(price), type, available));
    }

    private MockHttpServletRequestBuilder menuRequest(long requestedPlace, long managerPlace) {
        String token = tokens.issue(
                "manager",
                Map.of("employee_id", 1L, "role", "MANAGER", "place_id", managerPlace, "full_name", "Менеджер"));
        return get("/api/v1/business/places/{id}/menu", requestedPlace)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }
}
