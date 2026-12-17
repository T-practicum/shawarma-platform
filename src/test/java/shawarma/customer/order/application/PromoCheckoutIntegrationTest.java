package shawarma.customer.order.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.support.MutableClock;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "security.admin.password=promo-admin-test-secret")
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({PostgresTestConfiguration.class, PromoCheckoutIntegrationTest.MutableClockConfiguration.class})
class PromoCheckoutIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-11-07T12:00:00Z");
    private static final String ORDERS = "/api/v1/orders";
    private static final String PREVIEW_PATH = "/api/v1/cart/promo-code/preview";
    private static final String MANAGEMENT = "/api/v1/business/places/{placeId}/promo-codes";
    private static final String ADMIN_PROMOS = "/api/v1/admin/promo-codes";
    private static final String ADMIN_PROMO = ADMIN_PROMOS + "/{promoId}";
    private static final String ADMIN_HEADER = "X-Admin-Password";
    private static final String PROMO_ID = "promo_code_id";
    private static final String CODE_FIELD = "code";
    private static final String DISCOUNT_TYPE = "discount_type";
    private static final String DISCOUNT_VALUE = "discount_value";
    private static final String MANAGER = "MANAGER";
    private static final String CODE_PATH = "$.code";
    private static final String ONCE = "once_per_user";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JwtTokenIssuer tokens;

    @Autowired
    private MutableClock clock;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private Place firstPlace;
    private Place secondPlace;

    @BeforeEach
    void setup() {
        clock.set(NOW);
        firstPlace = createPlace();
        secondPlace = createPlace();
    }

    @Test
    void previewsPersonalDiscountAndSnapshotsTheRecalculatedPriceForBothContours() throws Exception {
        var owner = customerWithCart(firstPlace);
        var wrongCustomer = customerWithCart(firstPlace);
        var manager = staff(firstPlace, MANAGER);
        String code = "PERSONAL-" + firstPlace.id();
        mvc.perform(request(
                        post(MANAGEMENT, firstPlace.id()),
                        manager.token(),
                        Map.of(
                                CODE_FIELD,
                                " " + code.toLowerCase(java.util.Locale.ROOT) + " ",
                                "user_id",
                                owner.id(),
                                DISCOUNT_TYPE,
                                "PERCENT",
                                DISCOUNT_VALUE,
                                10,
                                "starts_at",
                                NOW.toString(),
                                "max_uses",
                                3)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath(CODE_PATH).value(code));

        preview(wrongCustomer, code)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("PROMO_CODE_NOT_APPLICABLE"));
        preview(owner, code)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subtotal_amount").value(10.05))
                .andExpect(jsonPath("$.discount_amount").value(1.01))
                .andExpect(jsonPath("$.total_amount").value(9.04));
        assertThat(uses(code)).isZero();

        jdbc.sql("UPDATE menu_items SET base_price = 12.05 WHERE id = :id")
                .param("id", firstPlace.menuItemId())
                .update();
        var response = order(owner, code)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.subtotal_amount").value(12.05))
                .andExpect(jsonPath("$.discount_amount").value(1.21))
                .andExpect(jsonPath("$.total_amount").value(10.84))
                .andReturn();
        long orderId = json.readTree(response.getResponse().getContentAsString())
                .get("order_id")
                .asLong();
        mvc.perform(get("/api/v1/kitchen/orders/{orderId}", orderId)
                        .header("Authorization", "Bearer " + manager.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_amount").value(10.84));
        assertThat(uses(code)).isEqualTo(1);

        for (int use = 2; use <= 3; use++) {
            completeAndAdvance(owner);
            addItem(owner, firstPlace);
            order(owner, code).andExpect(status().isCreated());
        }
        completeAndAdvance(owner);
        addItem(owner, firstPlace);
        order(owner, code)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("PROMO_CODE_NOT_APPLICABLE"));
        assertThat(uses(code)).isEqualTo(3);
    }

    private void completeAndAdvance(Actor customer) {
        jdbc.sql("""
                UPDATE orders SET status = 'COMPLETED', completed_at = :now
                WHERE user_id = :customer AND status = 'ACCEPTED'
                """)
                .param("now", clock.instant().atOffset(ZoneOffset.UTC))
                .param("customer", customer.id())
                .update();
        clock.set(clock.instant().plusSeconds(60));
    }

    @Test
    void enforcesManagerScopeAndKeepsDisabledCodesUnique() throws Exception {
        var manager = staff(firstPlace, MANAGER);
        var otherManager = staff(secondPlace, MANAGER);
        var cook = staff(firstPlace, "COOK");
        String code = "PLACE-" + firstPlace.id();
        var body = Map.of(CODE_FIELD, code, DISCOUNT_TYPE, "FIXED", DISCOUNT_VALUE, 2);
        mvc.perform(request(post(MANAGEMENT, firstPlace.id()), cook.token(), body))
                .andExpect(status().isForbidden());
        mvc.perform(request(post(MANAGEMENT, secondPlace.id()), manager.token(), body))
                .andExpect(status().isForbidden());
        var response = mvc.perform(request(post(MANAGEMENT, firstPlace.id()), manager.token(), body))
                .andExpect(status().isCreated())
                .andReturn();
        long promoId = json.readTree(response.getResponse().getContentAsString())
                .get(PROMO_ID)
                .asLong();

        var wrongPlaceCustomer = customerWithCart(secondPlace);
        var rightPlaceCustomer = customerWithCart(firstPlace);
        preview(wrongPlaceCustomer, code).andExpect(status().isConflict());
        preview(rightPlaceCustomer, code).andExpect(status().isOk());
        mvc.perform(request(delete(MANAGEMENT + "/{promoId}", secondPlace.id(), promoId), otherManager.token(), null))
                .andExpect(status().isNotFound());
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(request(delete(MANAGEMENT + "/{promoId}", firstPlace.id(), promoId), manager.token(), null))
                    .andExpect(status().isNoContent());
        }
        preview(rightPlaceCustomer, code).andExpect(status().isConflict());
        mvc.perform(request(post(MANAGEMENT, secondPlace.id()), otherManager.token(), body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("PROMO_CODE_ALREADY_EXISTS"));

        jdbc.sql("UPDATE employees SET role = 'COOK' WHERE id = :id")
                .param("id", manager.id())
                .update();
        mvc.perform(request(post(MANAGEMENT, firstPlace.id()), manager.token(), body))
                .andExpect(status().isForbidden());
    }

    @Test
    void listsOnlyPlaceCodesWithStablePagination() throws Exception {
        var manager = staff(firstPlace, MANAGER);
        String firstCode = "GENERAL-" + firstPlace.id();
        long firstId = createPlacePromo(
                firstPlace, manager, Map.of(CODE_FIELD, firstCode, DISCOUNT_TYPE, "FIXED", DISCOUNT_VALUE, 2));
        String secondCode = "SPENT-" + firstPlace.id();
        var customer = customerWithCart(firstPlace);
        var expiresAt = NOW.minusSeconds(60);
        long secondId = createPlacePromo(
                firstPlace,
                manager,
                Map.of(
                        CODE_FIELD,
                        secondCode,
                        DISCOUNT_TYPE,
                        "PERCENT",
                        DISCOUNT_VALUE,
                        10,
                        "user_id",
                        customer.id(),
                        "max_uses",
                        1,
                        "expires_at",
                        expiresAt.toString()));
        createPlacePromo(
                secondPlace,
                staff(secondPlace, MANAGER),
                Map.of(CODE_FIELD, "OTHER-" + secondPlace.id(), DISCOUNT_TYPE, "FIXED", DISCOUNT_VALUE, 2));
        createGlobalPromo(NOW.plusSeconds(60));
        jdbc.sql("UPDATE promo_codes SET used_count = 1 WHERE id = :id")
                .param("id", secondId)
                .update();
        mvc.perform(request(delete(MANAGEMENT + "/{promoId}", firstPlace.id(), secondId), manager.token(), null))
                .andExpect(status().isNoContent());

        var firstPage = mvc.perform(request(get(MANAGEMENT, firstPlace.id()), manager.token(), null)
                        .param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].promo_code_id").value(secondId))
                .andExpect(jsonPath("$.items[0].code").value(secondCode))
                .andExpect(jsonPath("$.items[0].user_id").value(customer.id()))
                .andExpect(jsonPath("$.items[0].expires_at").value(expiresAt.toString()))
                .andExpect(jsonPath("$.items[0].max_uses").value(1))
                .andExpect(jsonPath("$.items[0].used_count").value(1))
                .andExpect(jsonPath("$.items[0].disabled_at").value(NOW.toString()))
                .andExpect(jsonPath("$.next_cursor").isNotEmpty())
                .andReturn();
        String cursor = json.readTree(firstPage.getResponse().getContentAsString())
                .get("next_cursor")
                .asString();

        mvc.perform(request(get(MANAGEMENT, firstPlace.id()), manager.token(), null)
                        .param("limit", "1")
                        .param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items":[{"promo_code_id":%d,"code":"%s","discount_type":"FIXED","discount_value":2,\
                                   "user_id":null,"starts_at":null,"expires_at":null,"max_uses":null,\
                                   "once_per_user":false,"used_count":0,"created_at":"%s","disabled_at":null}],"next_cursor":null}\
                        """.formatted(firstId, firstCode, NOW), JsonCompareMode.STRICT));
    }

    @Test
    void requiresCurrentManagerOfTheRequestedPlaceToListCodes() throws Exception {
        var manager = staff(firstPlace, MANAGER);
        mvc.perform(get(MANAGEMENT, firstPlace.id())).andExpect(status().isUnauthorized());
        mvc.perform(request(get(MANAGEMENT, secondPlace.id()), manager.token(), null))
                .andExpect(status().isForbidden());
        mvc.perform(request(
                        get(MANAGEMENT, firstPlace.id()),
                        staff(firstPlace, "COOK").token(),
                        null))
                .andExpect(status().isForbidden());

        jdbc.sql("UPDATE employees SET role = 'COOK' WHERE id = :id")
                .param("id", manager.id())
                .update();
        mvc.perform(request(get(MANAGEMENT, firstPlace.id()), manager.token(), null))
                .andExpect(status().isForbidden());
        jdbc.sql("UPDATE employees SET is_active = false WHERE id = :id")
                .param("id", manager.id())
                .update();
        mvc.perform(request(get(MANAGEMENT, firstPlace.id()), manager.token(), null))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void returnsAnEmptyPageAndRejectsInvalidPagination() throws Exception {
        var manager = staff(firstPlace, MANAGER);
        mvc.perform(request(get(MANAGEMENT, firstPlace.id()), manager.token(), null))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items":[],"next_cursor":null}
                        """, JsonCompareMode.STRICT));
        mvc.perform(request(get(MANAGEMENT, firstPlace.id()), manager.token(), null)
                        .param("limit", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH).value("VALIDATION_ERROR"));
        mvc.perform(request(get(MANAGEMENT, firstPlace.id()), manager.token(), null)
                        .param("cursor", "invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH).value("VALIDATION_ERROR"));
    }

    @Test
    void adminCreatesListsAndDisablesGlobalCodesIndependentlyOfPlaceCodes() throws Exception {
        String firstCode = createGlobalPromo(NOW.plusSeconds(60));
        long firstId =
                jdbc.sql("""
                SELECT id FROM promo_codes
                WHERE code = :code AND place_id IS NULL AND created_by_employee_id IS NULL
                """).param(CODE_FIELD, firstCode).query(Long.class).single();
        String secondCode = "WIDE-" + firstPlace.id();
        long secondId = createdPromoId(mvc.perform(adminCreate(fixedPromo(secondCode)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath(CODE_PATH).value(secondCode)));
        var manager = staff(firstPlace, MANAGER);
        String placeCode = "LOCAL-" + firstPlace.id();
        long placeId = createPlacePromo(firstPlace, manager, fixedPromo(placeCode));

        var first = customerWithCart(firstPlace);
        var second = customerWithCart(secondPlace);
        preview(first, firstCode).andExpect(status().isOk());
        preview(second, firstCode).andExpect(status().isOk());
        mvc.perform(adminCreate(fixedPromo(placeCode)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("PROMO_CODE_ALREADY_EXISTS"));
        mvc.perform(request(delete(MANAGEMENT + "/{promoId}", firstPlace.id(), firstId), manager.token(), null))
                .andExpect(status().isNotFound());
        mvc.perform(admin(delete(ADMIN_PROMO, placeId)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath(CODE_PATH).value("RESOURCE_NOT_FOUND"));

        mvc.perform(admin(delete(ADMIN_PROMO, secondId))).andExpect(status().isNoContent());
        clock.set(NOW.plusSeconds(1));
        mvc.perform(admin(delete(ADMIN_PROMO, secondId))).andExpect(status().isNoContent());
        preview(first, secondCode).andExpect(status().isConflict());

        var firstPage = mvc.perform(admin(get(ADMIN_PROMOS)).param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].promo_code_id").value(secondId))
                .andExpect(jsonPath("$.items[0].disabled_at").value(NOW.toString()))
                .andReturn();
        String cursor = json.readTree(firstPage.getResponse().getContentAsString())
                .get("next_cursor")
                .asString();
        mvc.perform(admin(get(ADMIN_PROMOS)).param("cursor", cursor).param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].promo_code_id").value(firstId));
    }

    @Test
    void globalPromoOperationsRequireTheAdminSecret() throws Exception {
        var manager = staff(firstPlace, MANAGER);
        mvc.perform(request(post(ADMIN_PROMOS), manager.token(), fixedPromo("NOT-ADMIN")))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN_PROMOS)).andExpect(status().isUnauthorized());
        mvc.perform(delete(ADMIN_PROMO, 1).header(ADMIN_HEADER, "wrong")).andExpect(status().isUnauthorized());
    }

    @Test
    void globalPromoCreationValidatesTheDiscountAndCustomer() throws Exception {
        mvc.perform(adminCreate(Map.of(CODE_FIELD, "INVALID-PCT", DISCOUNT_TYPE, "PERCENT", DISCOUNT_VALUE, 100.01)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH).value("VALIDATION_ERROR"));
        mvc.perform(adminCreate(Map.of(
                        CODE_FIELD,
                        "INVALID-USER",
                        DISCOUNT_TYPE,
                        "FIXED",
                        DISCOUNT_VALUE,
                        1,
                        "user_id",
                        Long.MAX_VALUE)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH).value("VALIDATION_ERROR"));
    }

    @ParameterizedTest
    @CsvSource({"FIXED, 10.05", "FIXED, 25.00", "PERCENT, 100"})
    void fullDiscountCreatesAnOrderForZeroWithoutAPayment(String type, BigDecimal value) throws Exception {
        var customer = customerWithCart(firstPlace);
        var manager = staff(firstPlace, MANAGER);
        String code = "FREE-" + firstPlace.id();
        mvc.perform(request(
                        post(MANAGEMENT, firstPlace.id()),
                        manager.token(),
                        Map.of(CODE_FIELD, code, DISCOUNT_TYPE, type, DISCOUNT_VALUE, value, "max_uses", 1)))
                .andExpect(status().isCreated());

        preview(customer, code)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.discount_amount").value(10.05))
                .andExpect(jsonPath("$.total_amount").value(0.0));
        assertThat(uses(code)).isZero();

        var response = order(customer, code)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.subtotal_amount").value(10.05))
                .andExpect(jsonPath("$.discount_amount").value(10.05))
                .andExpect(jsonPath("$.total_amount").value(0.0))
                .andReturn();
        long orderId = json.readTree(response.getResponse().getContentAsString())
                .get("order_id")
                .asLong();
        mvc.perform(get("/api/v1/kitchen/orders/{orderId}", orderId)
                        .header("Authorization", "Bearer " + manager.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_amount").value(0.0));
        assertThat(jdbc.sql("SELECT count(*) FROM payments WHERE order_id = :id")
                        .param("id", orderId)
                        .query(Long.class)
                        .single())
                .isZero();
        assertThat(uses(code)).isEqualTo(1);
    }

    @Test
    void onlyOneCheckoutCanUseTheLastGlobalSlotAndCancellationDoesNotRestoreIt() throws Exception {
        var first = customerWithCart(firstPlace);
        var second = customerWithCart(secondPlace);
        String code = createGlobalPromo(NOW.plusSeconds(60));

        try (var executor = Executors.newFixedThreadPool(2)) {
            var requests = transaction().execute(status -> {
                lockPromo(code);
                var firstCheckout = executor.submit(() -> order(first, code).andReturn());
                var secondCheckout = executor.submit(() -> order(second, code).andReturn());
                waitForPromoLocks(2);
                return List.of(firstCheckout, secondCheckout);
            });
            var firstResponse = requests.getFirst().get(10, TimeUnit.SECONDS).getResponse();
            var secondResponse = requests.getLast().get(10, TimeUnit.SECONDS).getResponse();
            assertThat(List.of(firstResponse.getStatus(), secondResponse.getStatus()))
                    .containsExactlyInAnyOrder(201, 409);
            boolean firstWon = firstResponse.getStatus() == 201;
            var winner = firstWon ? firstResponse : secondResponse;
            assertThat(json.readTree((firstWon ? secondResponse : firstResponse).getContentAsString())
                            .get(CODE_FIELD)
                            .asString())
                    .isEqualTo("PROMO_CODE_NOT_APPLICABLE");
            long orderId =
                    json.readTree(winner.getContentAsString()).get("order_id").asLong();
            assertThat(uses(code)).isEqualTo(1);
            var cook = staff(firstWon ? firstPlace : secondPlace, "COOK");
            mvc.perform(request(
                            patch("/api/v1/kitchen/orders/{orderId}/status", orderId),
                            cook.token(),
                            Map.of("status", "CANCELLED", "cancellation_reason", "OUT_OF_STOCK")))
                    .andExpect(status().isOk());
            assertThat(uses(code)).isEqualTo(1);
            order(firstWon ? second : first, code)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath(CODE_PATH).value("PROMO_CODE_NOT_APPLICABLE"));
        }
    }

    @Test
    void rejectsACodeThatExpiresWhileCheckoutWaitsForItsRow() throws Exception {
        var customer = customerWithCart(firstPlace);
        Instant expiry = NOW.plusSeconds(1);
        String code = createGlobalPromo(expiry);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var checkout = transaction().execute(status -> {
                lockPromo(code);
                var request = executor.submit(() -> order(customer, code)
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath(CODE_PATH).value("PROMO_CODE_NOT_APPLICABLE")));
                waitForPromoLocks(1);
                clock.set(expiry);
                return request;
            });
            checkout.get(10, TimeUnit.SECONDS);
        }
        assertThat(uses(code)).isZero();
        order(customer, null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.discount_amount").value(0));
    }

    @Test
    void checkoutOutsidePlaceHoursDoesNotWaitForThePromoRow() throws Exception {
        var customer = customerWithCart(firstPlace);
        String code = createGlobalPromo(NOW.plusSeconds(60));
        setPlaceClosingTime();
        clock.set(NOW.plusSeconds(1));

        try (var executor = Executors.newSingleThreadExecutor()) {
            transaction().executeWithoutResult(status -> {
                lockPromo(code);
                var checkout = executor.submit(() -> order(customer, code)
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath(CODE_PATH).value("PLACE_NOT_ACCEPTING_ORDERS")));
                assertThat(checkout).succeedsWithin(Duration.ofSeconds(10));
            });
        }
        assertThat(uses(code)).isZero();
    }

    @Test
    void checkoutRechecksPlaceHoursAfterWaitingForThePromoRow() throws Exception {
        var customer = customerWithCart(firstPlace);
        String code = createGlobalPromo(NOW.plusSeconds(60));
        setPlaceClosingTime();

        try (var executor = Executors.newSingleThreadExecutor()) {
            var checkout = transaction().execute(status -> {
                lockPromo(code);
                var request = executor.submit(() -> order(customer, code)
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath(CODE_PATH).value("PLACE_NOT_ACCEPTING_ORDERS")));
                waitForPromoLocks(1);
                clock.set(NOW.plusSeconds(1));
                return request;
            });
            checkout.get(10, TimeUnit.SECONDS);
        }
        assertThat(uses(code)).isZero();
    }

    @Test
    void checkoutSeesDeactivationCommittedWhileItWaitsForThePromoRow() throws Exception {
        var customer = customerWithCart(firstPlace);
        String code = createGlobalPromo(NOW.plusSeconds(60));
        try (var executor = Executors.newSingleThreadExecutor()) {
            var checkout = transaction().execute(status -> {
                lockPromo(code);
                jdbc.sql("UPDATE promo_codes SET disabled_at = :now WHERE code = :code")
                        .param(CODE_FIELD, code)
                        .param("now", NOW.atOffset(ZoneOffset.UTC))
                        .update();
                var request = executor.submit(() -> order(customer, code)
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath(CODE_PATH).value("PROMO_CODE_NOT_APPLICABLE")));
                waitForPromoLocks(1);
                return request;
            });
            checkout.get(10, TimeUnit.SECONDS);
        }
        assertThat(uses(code)).isZero();
    }

    @Test
    void oncePerAccountSurvivesCancellationAcrossPlacesAndDoesNotAffectOtherCustomers() throws Exception {
        String code = "ONCE-" + firstPlace.id();
        mvc.perform(adminCreate(Map.of(CODE_FIELD, code, DISCOUNT_TYPE, "FIXED", DISCOUNT_VALUE, 2, ONCE, true)))
                .andExpect(status().isCreated());
        var owner = customerWithCart(firstPlace);
        preview(owner, code).andExpect(status().isOk());
        preview(owner, code).andExpect(status().isOk());
        assertThat(uses(code)).isZero();
        var response = order(owner, code).andExpect(status().isCreated()).andReturn();
        long id = json.readTree(response.getResponse().getContentAsString())
                .get("order_id")
                .asLong();
        mvc.perform(request(
                        patch("/api/v1/kitchen/orders/{orderId}/status", id),
                        staff(firstPlace, "COOK").token(),
                        Map.of("status", "CANCELLED", "cancellation_reason", "OUT_OF_STOCK")))
                .andExpect(status().isOk());

        addItem(owner, secondPlace);
        clock.set(NOW.plusSeconds(59));
        order(owner, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ORDER_COOLDOWN_ACTIVE"));
        clock.set(NOW.plusSeconds(60));
        preview(owner, code)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("PROMO_CODE_NOT_APPLICABLE"));
        order(owner, code)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("PROMO_CODE_NOT_APPLICABLE"));
        assertThat(uses(code)).isOne();
        order(owner, null).andExpect(status().isCreated());
        order(customerWithCart(secondPlace), code).andExpect(status().isCreated());
        assertThat(uses(code)).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "0", "1", "\"true\""})
    void rejectsNonBooleanOncePerUser(String flag) throws Exception {
        mvc.perform(admin(post(ADMIN_PROMOS))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                {"code":"FLAG","discount_type":"FIXED","discount_value":1,"once_per_user":%s}\
                """.formatted(flag)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(CODE_PATH).value("VALIDATION_ERROR"));
    }

    @Test
    void firstOrderLimitAppliesBeforeFullDiscountAndRejectsWithoutSpendingPromoOrKey() throws Exception {
        var manager = staff(firstPlace, MANAGER);
        String code = "FREEFIRST-" + firstPlace.id();
        createPlacePromo(
                firstPlace,
                manager,
                Map.of(CODE_FIELD, code, DISCOUNT_TYPE, "PERCENT", DISCOUNT_VALUE, 100, ONCE, true));
        mvc.perform(request(get(MANAGEMENT, firstPlace.id()), manager.token(), null))
                .andExpect(jsonPath("$.items[0].once_per_user").value(true));
        var customer = customerWithCart(firstPlace);
        String key = UUID.randomUUID().toString();
        setPrice(firstPlace, "4000.01");
        preview(customer, code)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_amount").value(0));
        mvc.perform(request(post(ORDERS), customer.token(), Map.of("promo_code", code))
                        .header("Idempotency-Key", key))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ORDER_VALUE_LIMIT_EXCEEDED"));
        assertThat(uses(code)).isZero();
        setPrice(firstPlace, "4000");
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(request(post(ORDERS), customer.token(), Map.of("promo_code", code))
                            .header("Idempotency-Key", key))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.subtotal_amount").value(4000));
        }
        assertThat(uses(code)).isOne();
        clock.set(NOW.plusSeconds(60));
        addItem(customer, secondPlace);
        order(customer, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath(CODE_PATH).value("ACTIVE_ORDER_LIMIT_EXCEEDED"));
    }

    private void setPrice(Place place, String price) {
        jdbc.sql("UPDATE menu_items SET base_price = :price WHERE id = :id")
                .param("price", new BigDecimal(price))
                .param("id", place.menuItemId())
                .update();
    }

    private Place createPlace() {
        long id = jdbc.sql("""
                INSERT INTO places (name, address, status, opening_time, closing_time)
                VALUES ('Точка', 'Адрес', 'OPEN', '00:00', '23:59') RETURNING id
                """).query(Long.class).single();
        long item = jdbc.sql("""
                INSERT INTO menu_items (place_id, name, base_price, category, cooking_time)
                VALUES (:placeId, 'Шаурма', 10.05, 'SHAWARMA', 4) RETURNING id
                """).param("placeId", id).query(Long.class).single();
        return new Place(id, item);
    }

    private Actor customerWithCart(Place place) throws Exception {
        String phone = UUID.randomUUID().toString().substring(0, 18);
        long id = jdbc.sql(
                        "INSERT INTO users (phone, name, password_hash) VALUES (:phone, 'Клиент', 'unused') RETURNING id")
                .param("phone", phone)
                .query(Long.class)
                .single();
        var actor =
                new Actor(id, tokens.issue(phone, Map.of("user_id", id, "name", "Клиент", "role", "ROLE_CUSTOMER")));
        addItem(actor, place);
        return actor;
    }

    private void addItem(Actor actor, Place place) throws Exception {
        mvc.perform(request(
                        post("/api/v1/cart/items"),
                        actor.token(),
                        Map.of("menu_item_id", place.menuItemId(), "quantity", 1, "selected_modifiers", List.of())))
                .andExpect(status().isCreated());
    }

    private Actor staff(Place place, String role) {
        String username = UUID.randomUUID().toString();
        long id = jdbc.sql("""
                INSERT INTO employees (place_id, username, password_hash, full_name, role)
                VALUES (:place, :username, 'unused', 'Сотрудник', :role) RETURNING id
                """)
                .param("place", place.id())
                .param("username", username)
                .param("role", role)
                .query(Long.class)
                .single();
        return new Actor(
                id,
                tokens.issue(
                        username,
                        Map.of("employee_id", id, "role", role, "place_id", place.id(), "full_name", "Сотрудник")));
    }

    private long createPlacePromo(Place place, Actor manager, Map<String, ?> body) throws Exception {
        return createdPromoId(mvc.perform(request(post(MANAGEMENT, place.id()), manager.token(), body))
                .andExpect(status().isCreated()));
    }

    private long createdPromoId(ResultActions result) throws Exception {
        var response = result.andReturn();
        return json.readTree(response.getResponse().getContentAsString())
                .get(PROMO_ID)
                .asLong();
    }

    private String createGlobalPromo(Instant expiresAt) throws Exception {
        String code = "GLOBAL-" + firstPlace.id();
        mvc.perform(adminCreate(Map.of(
                        CODE_FIELD,
                        code,
                        DISCOUNT_TYPE,
                        "FIXED",
                        DISCOUNT_VALUE,
                        1,
                        "max_uses",
                        1,
                        "expires_at",
                        expiresAt.toString())))
                .andExpect(status().isCreated());
        return code;
    }

    private static Map<String, ?> fixedPromo(String code) {
        return Map.of(CODE_FIELD, code, DISCOUNT_TYPE, "FIXED", DISCOUNT_VALUE, 2);
    }

    private MockHttpServletRequestBuilder adminCreate(Map<String, ?> body) {
        return admin(post(ADMIN_PROMOS)).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }

    private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
        return request.header(ADMIN_HEADER, "promo-admin-test-secret");
    }

    private long uses(String code) {
        return jdbc.sql("SELECT used_count FROM promo_codes WHERE code = :code")
                .param(CODE_FIELD, code)
                .query(Long.class)
                .single();
    }

    private void lockPromo(String code) {
        jdbc.sql("SELECT id FROM promo_codes WHERE code = :code FOR NO KEY UPDATE")
                .param(CODE_FIELD, code)
                .query(Long.class)
                .single();
    }

    private void setPlaceClosingTime() {
        jdbc.sql("UPDATE places SET closing_time = '17:15' WHERE id = :id")
                .param("id", firstPlace.id())
                .update();
    }

    private void waitForPromoLocks(int expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        do {
            jdbc.sql("SELECT pg_stat_clear_snapshot()")
                    .query((row, index) -> true)
                    .single();
            int waiting = jdbc.sql("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname = current_database() AND wait_event_type = 'Lock'
                      AND query LIKE '%FROM promo_codes%' AND query LIKE '%FOR NO KEY UPDATE%'
                    """).query(Integer.class).single();
            if (waiting == expected) {
                return;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new AssertionError(exception);
            }
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Запросы не дождались блокировки промокода");
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactionManager);
    }

    private ResultActions order(Actor customer, String code) throws Exception {
        return mvc.perform(
                request(post(ORDERS), customer.token(), code == null ? Map.of() : Map.of("promo_code", code)));
    }

    private ResultActions preview(Actor customer, String code) throws Exception {
        return mvc.perform(request(post(PREVIEW_PATH), customer.token(), Map.of("promo_code", code)));
    }

    private MockHttpServletRequestBuilder request(
            MockHttpServletRequestBuilder request, String token, Map<String, ?> body) {
        request.header("Authorization", "Bearer " + token);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        return request;
    }

    private record Place(long id, long menuItemId) {}

    private record Actor(long id, String token) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class MutableClockConfiguration {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(NOW);
        }
    }
}
