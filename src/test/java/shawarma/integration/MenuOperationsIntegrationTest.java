package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.security.EmployeePrincipal;
import shawarma.business.menu.application.MenuCommandService;
import shawarma.business.menu.application.StopListService;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.shared.menu.ModifierType;
import shawarma.support.MutableClock;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

/** Запросы завершают настоящие транзакции: проверяем сохранение и откат через отдельное чтение БД. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({PostgresTestConfiguration.class, MenuOperationsIntegrationTest.ClockConfiguration.class})
class MenuOperationsIntegrationTest {

    private static final String MODIFIER_TARGET = "MODIFIER";
    private static final String MENU_ITEM_TARGET = "MENU_ITEM";
    private static final String VALIDATION_ERROR_CODE = "VALIDATION_ERROR";
    private static final String ERROR_CODE_PATH = "$.code";
    private static final String NAME_FIELD = "name";
    private static final String MODIFIERS_PATH_SUFFIX = "/modifiers";
    private static final Instant NOW = Instant.parse("2026-11-08T07:00:00Z");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JwtTokenIssuer tokens;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private MutableClock clock;

    @Autowired
    private MenuCommandService commands;

    @Autowired
    private StopListService stopList;

    private long own;
    private long foreign;
    private long item;
    private long otherItem;
    private long modifier;
    private long foreignItem;
    private long foreignModifier;

    @BeforeEach
    void prepare() {
        clock.set(NOW);
        own = insertPlace();
        foreign = insertPlace();
        item = insertItem(own);
        otherItem = insertItem(own);
        foreignItem = insertItem(foreign);
        modifier = insertModifier(item);
        foreignModifier = insertModifier(foreignItem);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update(
                "DELETE FROM order_items WHERE order_id IN (SELECT id FROM orders WHERE place_id IN (?, ?))",
                own,
                foreign);
        jdbc.update("DELETE FROM orders WHERE place_id IN (?, ?)", own, foreign);
        jdbc.update("DELETE FROM menu_items WHERE place_id IN (?, ?)", own, foreign);
        jdbc.update("DELETE FROM places WHERE id IN (?, ?)", own, foreign);
    }

    @Test
    void createsEditsArchivesAndRestoresDishWithoutChangingAvailabilityOrModifiers() throws Exception {
        var created = perform(post(menuPath()), """
				{"name":"Новое блюдо","description":"Описание","base_price":99999999.99,"category":"SHAWARMA","cooking_time":10}
				""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.is_available").value(true))
                .andExpect(jsonPath("$.is_archived").value(false))
                .andExpect(jsonPath("$.modifiers").isEmpty())
                .andReturn()
                .getResponse();
        long createdId = json.readTree(created.getContentAsString()).get("id").asLong();
        assertThat(created.getHeader("Location")).isEqualTo(menuPath() + "/" + createdId);
        assertThat(jdbc.queryForObject(
                        "SELECT base_price FROM menu_items WHERE id = ?", java.math.BigDecimal.class, createdId))
                .isEqualByComparingTo("99999999.99");

        perform(patch(itemPath()), "{\"name\":\"Новое имя\",\"is_archived\":true,\"category\":\"DRINKS\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Описание"))
                .andExpect(jsonPath("$.category").value("DRINKS"))
                .andExpect(jsonPath("$.is_archived").value(true))
                .andExpect(jsonPath("$.is_available").value(true))
                .andExpect(jsonPath("$.modifiers[0].id").value(modifier));
        perform(get(menuPath()), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(item))
                .andExpect(jsonPath("$[0].is_archived").value(true));
        perform(patch(itemPath()), "{\"description\":null,\"is_archived\":false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").isEmpty())
                .andExpect(jsonPath("$.name").value("Новое имя"))
                .andExpect(jsonPath("$.is_archived").value(false));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM modifiers WHERE menu_item_id = ?", Integer.class, item))
                .isEqualTo(1);
    }

    @Test
    void modifierCrudChecksFinalPriceAndPreservesStoredOrderSnapshots() throws Exception {
        long order = requireNonNull(jdbc.queryForObject("""
				INSERT INTO orders (user_id, customer_name, place_id, total_amount, status, created_at)
				VALUES ((SELECT min(id) FROM users), 'Клиент', ?, 280, 'ACCEPTED', ?) RETURNING id
				""", Long.class, own, java.sql.Timestamp.from(NOW)));
        jdbc.update("""
				INSERT INTO order_items (order_id, menu_item_id, dish_name, base_price, quantity, subtotal, modifiers_snapshot)
				VALUES (?, ?, 'Блюдо', 250, 1, 280, '[{"type":"ADDON","name":"Соус","price":30}]'::jsonb)
				""", order, item);
        String snapshot = jdbc.queryForObject(
                "SELECT modifiers_snapshot::text FROM order_items WHERE order_id = ?", String.class, order);

        perform(
                        post(itemPath() + MODIFIERS_PATH_SUFFIX),
                        "{\"name\":\"Без лука\",\"price\":0.00,\"type\":\"EXCLUSION\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.is_available").value(true));
        perform(
                        post(itemPath() + MODIFIERS_PATH_SUFFIX),
                        "{\"name\":\"Сыр\",\"price\":0.10,\"type\":\"ADDON\",\"is_available\":false}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.is_available").value(false));
        perform(patch(modifierPath()), "{\"name\":\"Нельзя сохранить\",\"type\":\"EXCLUSION\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(VALIDATION_ERROR_CODE));
        assertThat(jdbc.queryForObject("SELECT name FROM modifiers WHERE id = ?", String.class, modifier))
                .isEqualTo("Соус");
        perform(patch(modifierPath()), "{\"type\":\"EXCLUSION\",\"price\":0.000}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("EXCLUSION"))
                .andExpect(jsonPath("$.price").value(0));
        perform(patch(modifierPath()), "{\"price\":0.01}").andExpect(status().isBadRequest());
        perform(patch(modifierPath()), "{\"type\":\"ADDON\",\"price\":0.10}").andExpect(status().isOk());
        perform(patch(itemPath()), "{\"is_archived\":true}").andExpect(status().isOk());
        perform(delete(modifierPath()), "")
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        perform(delete(modifierPath()), "").andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject(
                        "SELECT modifiers_snapshot::text FROM order_items WHERE order_id = ?", String.class, order))
                .isEqualTo(snapshot);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM menu_items WHERE id = ?", Integer.class, item))
                .isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"name\":null}",
                "{\"base_price\":null}",
                "{\"base_price\":0.99}",
                "{\"base_price\":100000000}",
                "{\"base_price\":1.001}",
                "{\"category\":null}",
                "{\"category\":\"OTHER\"}",
                "{\"cooking_time\":null}",
                "{\"cooking_time\":0}",
                "{\"cooking_time\":1.5}",
                "{\"cooking_time\":2147483648}",
                "{\"is_archived\":null}",
                "{\"is_archived\":\"false\"}",
                "{\"is_archived\":0}",
                "{\"is_available\":false}",
                "{\"name\":\"Новое\",\"unknown\":1}"
            })
    void rejectsInvalidDishPatchWithoutChanges(String body) throws Exception {
        String before =
                jdbc.queryForObject("SELECT row_to_json(i)::text FROM menu_items i WHERE id = ?", String.class, item);
        perform(patch(itemPath()), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(VALIDATION_ERROR_CODE));
        assertThat(jdbc.queryForObject(
                        "SELECT row_to_json(i)::text FROM menu_items i WHERE id = ?", String.class, item))
                .isEqualTo(before);
    }

    @ParameterizedTest
    @MethodSource("wrongItemJsonTypes")
    void itemCreateAndPatchRejectWrongJsonTypesWithoutChanges(String field, Object value) throws Exception {
        Map<String, Object> fields = new LinkedHashMap<>(
                Map.of(NAME_FIELD, "Блюдо", "base_price", 250, "category", "SHAWARMA", "cooking_time", 10));
        fields.put(field, value);
        String before =
                jdbc.queryForObject("SELECT row_to_json(i)::text FROM menu_items i WHERE id = ?", String.class, item);
        int count = requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM menu_items WHERE place_id = ?", Integer.class, own));
        perform(post(menuPath()), json.writeValueAsString(fields))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(VALIDATION_ERROR_CODE));
        perform(patch(itemPath()), json.writeValueAsString(Map.of(field, value)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(VALIDATION_ERROR_CODE));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM menu_items WHERE place_id = ?", Integer.class, own))
                .isEqualTo(count);
        assertThat(jdbc.queryForObject(
                        "SELECT row_to_json(i)::text FROM menu_items i WHERE id = ?", String.class, item))
                .isEqualTo(before);
    }

    static Stream<Arguments> wrongItemJsonTypes() {
        return Stream.of(
                Arguments.of(NAME_FIELD, 123),
                Arguments.of(NAME_FIELD, false),
                Arguments.of("description", 123),
                Arguments.of("category", 1),
                Arguments.of("category", true),
                Arguments.of("base_price", "250.00"),
                Arguments.of("category", " SHAWARMA "),
                Arguments.of("category", "0"),
                Arguments.of("base_price", true),
                Arguments.of("cooking_time", "10"),
                Arguments.of("cooking_time", 10.0));
    }

    @ParameterizedTest
    @MethodSource("wrongModifierJsonTypes")
    void modifierCreateAndPatchRejectWrongJsonTypesWithoutChanges(String field, Object value) throws Exception {
        Map<String, Object> fields = new LinkedHashMap<>(Map.of(NAME_FIELD, "Соус", "price", 30, "type", "ADDON"));
        fields.put(field, value);
        String before = jdbc.queryForObject(
                "SELECT row_to_json(m)::text FROM modifiers m WHERE id = ?", String.class, modifier);
        int count = requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM modifiers WHERE menu_item_id = ?", Integer.class, item));
        perform(post(itemPath() + MODIFIERS_PATH_SUFFIX), json.writeValueAsString(fields))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(VALIDATION_ERROR_CODE));
        perform(patch(modifierPath()), json.writeValueAsString(Map.of(field, value)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(VALIDATION_ERROR_CODE));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM modifiers WHERE menu_item_id = ?", Integer.class, item))
                .isEqualTo(count);
        assertThat(jdbc.queryForObject(
                        "SELECT row_to_json(m)::text FROM modifiers m WHERE id = ?", String.class, modifier))
                .isEqualTo(before);
    }

    static Stream<Arguments> wrongModifierJsonTypes() {
        return Stream.of(
                Arguments.of(NAME_FIELD, 123),
                Arguments.of(NAME_FIELD, false),
                Arguments.of("type", 0),
                Arguments.of("type", true),
                Arguments.of("type", " ADDON "),
                Arguments.of("type", "0"),
                Arguments.of("price", "30.00"),
                Arguments.of("price", false),
                Arguments.of("is_available", "false"),
                Arguments.of("is_available", 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t\r\n", "\u2003"})
    void blankNamesAreRejectedOnCreateAndPatchWithoutChanges(String name) throws Exception {
        var dishesBefore = jdbc.queryForList("SELECT * FROM menu_items WHERE place_id = ? ORDER BY id", own);
        var modifiersBefore = jdbc.queryForList("SELECT * FROM modifiers WHERE menu_item_id = ? ORDER BY id", item);
        String dishBody = json.writeValueAsString(
                Map.of(NAME_FIELD, name, "base_price", 250, "category", "SHAWARMA", "cooking_time", 10));
        String modifierBody = json.writeValueAsString(Map.of(NAME_FIELD, name, "price", 30, "type", "ADDON"));
        String patchBody = json.writeValueAsString(Map.of(NAME_FIELD, name));

        perform(post(menuPath()), dishBody)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(VALIDATION_ERROR_CODE));
        perform(patch(itemPath()), patchBody)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(VALIDATION_ERROR_CODE));
        perform(post(itemPath() + MODIFIERS_PATH_SUFFIX), modifierBody)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(VALIDATION_ERROR_CODE));
        perform(patch(modifierPath()), patchBody)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(VALIDATION_ERROR_CODE));

        assertThat(jdbc.queryForList("SELECT * FROM menu_items WHERE place_id = ? ORDER BY id", own))
                .isEqualTo(dishesBefore);
        assertThat(jdbc.queryForList("SELECT * FROM modifiers WHERE menu_item_id = ? ORDER BY id", item))
                .isEqualTo(modifiersBefore);
    }

    @Test
    void validNamesKeepLeadingTrailingAndInternalSpaces() throws Exception {
        String name = "  Название  с пробелами  ";
        String dishBody = json.writeValueAsString(
                Map.of(NAME_FIELD, name, "base_price", 250, "category", "SHAWARMA", "cooking_time", 10));
        String modifierBody = json.writeValueAsString(Map.of(NAME_FIELD, name, "price", 30, "type", "ADDON"));
        String patchBody = json.writeValueAsString(Map.of(NAME_FIELD, name));

        perform(post(menuPath()), dishBody)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name));
        perform(patch(itemPath()), patchBody)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(name));
        perform(post(itemPath() + MODIFIERS_PATH_SUFFIX), modifierBody)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name));
        perform(patch(modifierPath()), patchBody)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(name));

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM menu_items WHERE place_id = ? AND name = ?", Integer.class, own, name))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM modifiers WHERE menu_item_id = ? AND name = ?",
                        Integer.class,
                        item,
                        name))
                .isEqualTo(2);
    }

    @Test
    void pricesAreReadWithoutRoundingThroughDouble() throws Exception {
        perform(patch(itemPath()), "{\"base_price\":1.0000000000000000001}").andExpect(status().isBadRequest());
        perform(patch(modifierPath()), "{\"price\":0.0000000000000000001}").andExpect(status().isBadRequest());
        perform(
                        post(itemPath() + MODIFIERS_PATH_SUFFIX),
                        "{\"name\":\"Без лука\",\"type\":\"EXCLUSION\",\"price\":1e-400}")
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"name\":null}",
                "{\"price\":null}",
                "{\"type\":null}",
                "{\"price\":-1}",
                "{\"price\":0.001}",
                "{\"price\":100000000}",
                "{\"type\":\"OTHER\"}",
                "{\"is_available\":false}",
                "{\"unknown\":1}"
            })
    void rejectsInvalidModifierPatch(String body) throws Exception {
        perform(patch(modifierPath()), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(VALIDATION_ERROR_CODE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.01", "-1", "0.001", "100000000"})
    void rejectsNonzeroExclusionOnCreate(String price) throws Exception {
        perform(
                        post(itemPath() + MODIFIERS_PATH_SUFFIX),
                        "{\"name\":\"Без лука\",\"price\":" + price + ",\"type\":\"EXCLUSION\"}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void validatesCreateRequestsAndUnicodeLengths() throws Exception {
        perform(post(menuPath()), "{}").andExpect(status().isBadRequest());
        perform(post(menuPath()), "{\"name\":\"Блюдо\",\"base_price\":10,\"category\":\"SNACKS\",\"cooking_time\":1.5}")
                .andExpect(status().isBadRequest());
        perform(
                        post(itemPath() + MODIFIERS_PATH_SUFFIX),
                        "{\"name\":\"Соус\",\"price\":0,\"type\":\"ADDON\",\"unknown\":1}")
                .andExpect(status().isBadRequest());
        perform(
                        post(itemPath() + MODIFIERS_PATH_SUFFIX),
                        "{\"name\":\"Соус\",\"price\":0,\"type\":\"ADDON\",\"is_available\":null}")
                .andExpect(status().isBadRequest());
        perform(patch(itemPath()), "{\"name\":\"" + "🌯".repeat(150) + "\",\"base_price\":1.000}")
                .andExpect(status().isOk());
        perform(patch(itemPath()), "{\"name\":\"" + "🌯".repeat(151) + "\"}").andExpect(status().isBadRequest());
        perform(patch(modifierPath()), "{\"name\":\"" + "🌯".repeat(101) + "\"}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void checksOwnershipAndNestedModifierPath() throws Exception {
        var itemsBefore =
                jdbc.queryForList("SELECT * FROM menu_items WHERE place_id IN (?, ?) ORDER BY id", own, foreign);
        var modifiersBefore = jdbc.queryForList(
                "SELECT * FROM modifiers WHERE menu_item_id IN (?, ?) ORDER BY id", item, foreignItem);
        perform(patch(menuPath() + "/" + foreignItem), "{\"name\":\"Чужое\"}").andExpect(status().isForbidden());
        perform(
                        post(menuPath() + "/" + foreignItem + MODIFIERS_PATH_SUFFIX),
                        "{\"name\":\"Соус\",\"price\":0,\"type\":\"ADDON\"}")
                .andExpect(status().isForbidden());
        perform(patch(menuPath() + "/" + otherItem + "/modifiers/" + modifier), "{\"name\":\"Другое\"}")
                .andExpect(status().isNotFound());
        perform(delete(menuPath() + "/" + otherItem + "/modifiers/" + modifier), "")
                .andExpect(status().isNotFound());
        perform(patch(menuPath() + "/" + Long.MAX_VALUE), "{\"name\":\"Нет\"}").andExpect(status().isNotFound());
        perform(
                        post("/api/v1/business/places/" + foreign + "/menu"),
                        "{\"name\":\"Блюдо\",\"base_price\":10,\"category\":\"SNACKS\",\"cooking_time\":1}")
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForList("SELECT * FROM menu_items WHERE place_id IN (?, ?) ORDER BY id", own, foreign))
                .isEqualTo(itemsBefore);
        assertThat(jdbc.queryForList(
                        "SELECT * FROM modifiers WHERE menu_item_id IN (?, ?) ORDER BY id", item, foreignItem))
                .isEqualTo(modifiersBefore);
    }

    @Test
    void stopListChangesMixedBatchAndKeepsArchiveIndependent() throws Exception {
        jdbc.update("UPDATE menu_items SET is_archived = true, is_available = false WHERE id = ?", item);
        String body = batch(change(modifier, MODIFIER_TARGET, false), change(item, MENU_ITEM_TARGET, true));
        mvc.perform(auth(post(stopPath()), "COOK", own).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.place_id").value(own))
                .andExpect(jsonPath("$.updated_at").value(NOW.toString()))
                .andExpect(jsonPath("$.items[0].id").value(modifier))
                .andExpect(jsonPath("$.items[0].is_available").value(false))
                .andExpect(jsonPath("$.items[1].is_available").value(true));
        assertThat(available("menu_items", item)).isTrue();
        assertThat(available("modifiers", modifier)).isFalse();
        assertThat(jdbc.queryForObject("SELECT is_archived FROM menu_items WHERE id = ?", Boolean.class, item))
                .isTrue();
        perform(post(stopPath()), batch(change(modifier, MODIFIER_TARGET, true)))
                .andExpect(status().isOk());
        assertThat(available("modifiers", modifier)).isTrue();
    }

    @Test
    void sameNumericIdIsAllowedForDifferentTypes() throws Exception {
        long sharedId = 7_000_000_000_000L + own;
        jdbc.update(
                "INSERT INTO menu_items (id, place_id, name, base_price, category, cooking_time) VALUES (?, ?, 'Блюдо', 1, 'SNACKS', 1)",
                sharedId,
                own);
        jdbc.update(
                "INSERT INTO modifiers (id, menu_item_id, name, price, type) VALUES (?, ?, 'Соус', 0, 'ADDON')",
                sharedId,
                sharedId);
        perform(
                        post(stopPath()),
                        batch(change(sharedId, MENU_ITEM_TARGET, false), change(sharedId, MODIFIER_TARGET, false)))
                .andExpect(status().isOk());
        assertThat(available("menu_items", sharedId)).isFalse();
        assertThat(available("modifiers", sharedId)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void rejectsDuplicatesBeforeCheckingExistence(boolean secondAvailability) throws Exception {
        perform(
                        post(stopPath()),
                        batch(
                                change(Long.MAX_VALUE, MENU_ITEM_TARGET, false),
                                change(Long.MAX_VALUE, MENU_ITEM_TARGET, secondAvailability)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE_PATH).value(VALIDATION_ERROR_CODE));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"items\":[]}",
                "{\"items\":[null]}",
                "{\"items\":[{\"id\":1,\"type\":\"MENU_ITEM\"}]}",
                "{\"items\":[{\"id\":1,\"type\":\"OTHER\",\"is_available\":false}]}",
                "{\"items\":[{\"id\":0,\"type\":\"MENU_ITEM\",\"is_available\":false}]}",
                "{\"items\":[{\"id\":1.5,\"type\":\"MENU_ITEM\",\"is_available\":false}]}",
                "{\"items\":[{\"id\":1,\"type\":0,\"is_available\":false}]}",
                "{\"items\":[{\"id\":1,\"type\":\"MENU_ITEM\",\"is_available\":\"false\"}]}"
            })
    void rejectsInvalidStopList(String body) throws Exception {
        perform(post(stopPath()), body).andExpect(status().isBadRequest());
    }

    @Test
    void anyMissingOrForeignElementRejectsEntireBatch() throws Exception {
        for (String invalid : List.of(
                change(Long.MAX_VALUE, MENU_ITEM_TARGET, false),
                change(Long.MAX_VALUE, MODIFIER_TARGET, false),
                change(foreignItem, MENU_ITEM_TARGET, false),
                change(foreignModifier, MODIFIER_TARGET, false))) {
            int expected = invalid.contains(Long.toString(Long.MAX_VALUE)) ? 404 : 403;
            perform(
                            post(stopPath()),
                            batch(
                                    change(item, MENU_ITEM_TARGET, false),
                                    change(modifier, MODIFIER_TARGET, false),
                                    invalid))
                    .andExpect(status().is(expected));
            assertThat(available("menu_items", item)).isTrue();
            assertThat(available("modifiers", modifier)).isTrue();
        }
    }

    @Test
    void servicesEnforceRolesEvenWithoutHttpFilters() {
        try {
            var cook = new EmployeePrincipal(1L, EmployeeRole.COOK, own, "Повар");
            SecurityContextHolder.getContext()
                    .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            cook, null, List.of(new SimpleGrantedAuthority("ROLE_COOK"))));
            assertThatThrownBy(() -> commands.createModifier(
                            own, item, "Соус", java.math.BigDecimal.ZERO, ModifierType.ADDON, true))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> commands.deleteModifier(own, item, modifier))
                    .isInstanceOf(AccessDeniedException.class);
            stopList.update(own, List.of(new StopListService.Change(item, StopListService.ItemType.MENU_ITEM, false)));
            assertThat(available("menu_items", item)).isFalse();
            assertThatThrownBy(() -> stopList.update(
                            foreign,
                            List.of(new StopListService.Change(
                                    foreignItem, StopListService.ItemType.MENU_ITEM, false))))
                    .isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void modifierDeletionWaitsForCheckoutShareLock() throws Exception {
        try (var executor = Executors.newSingleThreadExecutor();
                var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (var statement = connection.prepareStatement("SELECT id FROM modifiers WHERE id = ? FOR SHARE")) {
                    statement.setLong(1, modifier);
                    statement.executeQuery().close();
                }
                var request = auth(delete(modifierPath()), "MANAGER", own);
                var response = executor.submit(
                        () -> mvc.perform(request).andReturn().getResponse().getStatus());
                awaitBlocked(1);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM modifiers WHERE id = ?", Integer.class, modifier))
                        .isEqualTo(1);
                connection.commit();
                assertThat(response.get(10, TimeUnit.SECONDS)).isEqualTo(204);
            } finally {
                connection.rollback();
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM modifiers WHERE id = ?", Integer.class, modifier))
                .isZero();
    }

    @Test
    void patchWaitsForConcurrentAvailabilityChangeAndDoesNotOverwriteIt() throws Exception {
        try (var executor = Executors.newSingleThreadExecutor();
                var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (var statement =
                        connection.prepareStatement("UPDATE menu_items SET is_available = false WHERE id = ?")) {
                    statement.setLong(1, item);
                    statement.executeUpdate();
                }
                var request = auth(patch(itemPath()), "MANAGER", own).content("{\"name\":\"Новое имя\"}");
                var response =
                        executor.submit(() -> mvc.perform(request).andReturn().getResponse());
                awaitBlocked(1);
                connection.commit();
                var result = response.get(10, TimeUnit.SECONDS);
                assertThat(result.getStatus()).isEqualTo(200);
                assertThat(json.readTree(result.getContentAsString())
                                .get("is_available")
                                .asBoolean())
                        .isFalse();
            } finally {
                connection.rollback();
            }
        }
        assertThat(available("menu_items", item)).isFalse();
    }

    @Test
    void mixedBatchesWithOppositeRowOrderWaitForCheckoutAndReadClockAfterLock() throws Exception {
        // ID модификаторов чередуются между двумя блюдами.
        long otherModifier = insertModifier(otherItem);
        long secondModifier = insertModifier(item);
        long secondOtherModifier = insertModifier(otherItem);
        try (var executor = Executors.newFixedThreadPool(2);
                var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (var statement = connection.prepareStatement("SELECT id FROM menu_items WHERE id = ? FOR SHARE")) {
                    statement.setLong(1, item);
                    statement.executeQuery().close();
                }
                var firstRequest = auth(post(stopPath()), "COOK", own)
                        .content(batch(
                                change(item, MENU_ITEM_TARGET, false), change(modifier, MODIFIER_TARGET, false),
                                change(otherItem, MENU_ITEM_TARGET, false),
                                        change(otherModifier, MODIFIER_TARGET, false),
                                change(secondModifier, MODIFIER_TARGET, false),
                                        change(secondOtherModifier, MODIFIER_TARGET, false)));
                var secondRequest = auth(post(stopPath()), "MANAGER", own)
                        .content(batch(
                                change(secondOtherModifier, MODIFIER_TARGET, true),
                                        change(secondModifier, MODIFIER_TARGET, true),
                                change(otherModifier, MODIFIER_TARGET, true), change(otherItem, MENU_ITEM_TARGET, true),
                                change(modifier, MODIFIER_TARGET, true), change(item, MENU_ITEM_TARGET, true)));
                var first = executor.submit(
                        () -> mvc.perform(firstRequest).andReturn().getResponse());
                var second = executor.submit(
                        () -> mvc.perform(secondRequest).andReturn().getResponse());
                awaitBlocked(2);
                // Пока первый родитель занят, ни один запрос не должен блокировать второго раньше него.
                try (var statement =
                        connection.prepareStatement("SELECT id FROM menu_items WHERE id = ? FOR UPDATE NOWAIT")) {
                    statement.setLong(1, otherItem);
                    statement.executeQuery().close();
                }
                clock.set(NOW.plusSeconds(10));
                connection.commit();
                for (var response : List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))) {
                    assertThat(response.getStatus()).isEqualTo(200);
                    assertThat(json.readTree(response.getContentAsString())
                                    .get("items")
                                    .size())
                            .isEqualTo(6);
                    assertThat(json.readTree(response.getContentAsString())
                                    .get("updated_at")
                                    .asString())
                            .isEqualTo(NOW.plusSeconds(10).toString());
                }
            } finally {
                connection.rollback();
            }
        }
        boolean finalAvailability = available("menu_items", item);
        assertThat(available("menu_items", otherItem)).isEqualTo(finalAvailability);
        for (long id : List.of(modifier, otherModifier, secondModifier, secondOtherModifier)) {
            assertThat(available("modifiers", id)).isEqualTo(finalAvailability);
        }
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(auth(request, "MANAGER", own).content(body));
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, String role, long placeId) {
        String token = tokens.issue(
                "employee", Map.of("employee_id", 1L, "role", role, "place_id", placeId, "full_name", "Сотрудник"));
        return request.contentType(MediaType.APPLICATION_JSON).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private String menuPath() {
        return "/api/v1/business/places/" + own + "/menu";
    }

    private String itemPath() {
        return menuPath() + "/" + item;
    }

    private String modifierPath() {
        return itemPath() + "/modifiers/" + modifier;
    }

    private String stopPath() {
        return "/api/v1/business/places/" + own + "/stop-list";
    }

    private static String batch(String... changes) {
        return "{\"items\":[" + String.join(",", changes) + "]}";
    }

    private static String change(long id, String type, boolean available) {
        return "{\"id\":" + id + ",\"type\":\"" + type + "\",\"is_available\":" + available + "}";
    }

    private boolean available(String table, long id) {
        return requireNonNull(
                jdbc.queryForObject("SELECT is_available FROM " + table + " WHERE id = ?", Boolean.class, id));
    }

    private long insertPlace() {
        return requireNonNull(jdbc.queryForObject(
                "INSERT INTO places (name, address, status, opening_time, closing_time, created_at) VALUES ('Тест', 'Адрес', 'CLOSED', '10:00', '22:00', ?) RETURNING id",
                Long.class,
                java.sql.Timestamp.from(NOW)));
    }

    private long insertItem(long placeId) {
        return requireNonNull(jdbc.queryForObject(
                "INSERT INTO menu_items (place_id, name, description, base_price, category, cooking_time) VALUES (?, 'Блюдо', 'Описание', 250, 'SHAWARMA', 10) RETURNING id",
                Long.class,
                placeId));
    }

    private long insertModifier(long itemId) {
        return requireNonNull(jdbc.queryForObject(
                "INSERT INTO modifiers (menu_item_id, name, price, type) VALUES (?, 'Соус', 30, 'ADDON') RETURNING id",
                Long.class,
                itemId));
    }

    private void awaitBlocked(int count) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            int blocked = requireNonNull(jdbc.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock' AND (query LIKE '%menu_items%' OR query LIKE '%modifiers%')",
                    Integer.class));
            if (blocked >= count) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Запросы не дождались блокировки меню");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {
        @Bean
        @Primary
        MutableClock menuClock() {
            return new MutableClock(NOW);
        }
    }
}
