package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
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
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.security.EmployeePrincipal;
import shawarma.business.kitchen.application.KitchenOrderStatusService;
import shawarma.business.kitchen.persistence.KitchenOrderRepository;
import shawarma.business.place.domain.PlaceState;
import shawarma.business.place.persistence.PlaceEntity;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;
import shawarma.shared.place.PlaceStatus;
import shawarma.support.MutableClock;
import shawarma.support.PostgresTestConfiguration;

@SpringBootTest(properties = "INTEGRATION_ORDER_EVENTS_TOKEN=test-kitchen-events-token")
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import({PostgresTestConfiguration.class, KitchenOrderStatusIntegrationTest.ClockConfiguration.class})
class KitchenOrderStatusIntegrationTest {

    private static final String ERROR_CODE = "$.code";
    private static final String NEXT_CURSOR = "$.next_cursor";
    private static final String EVENTS_TOKEN = "test-kitchen-events-token";
    private static final String START_COOKING_REQUEST = "{\"status\":\"COOKING\"}";

    private static final Instant NOW = Instant.parse("2026-11-08T12:00:00Z");
    private static final Instant CREATED = NOW.minusSeconds(3600);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JwtTokenIssuer tokens;

    @Autowired
    private MutableClock clock;

    @Autowired
    private KitchenOrderStatusService service;

    @Autowired
    private KitchenOrderRepository orders;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final List<Long> createdOrders = new ArrayList<>();
    private final List<Long> createdPlaces = new ArrayList<>();
    private long own;
    private long foreign;
    private long user;

    @BeforeEach
    void fixtures() {
        clock.set(NOW);
        own = insertPlace();
        foreign = insertPlace();
        user = requireNonNull(jdbc.queryForObject("SELECT id FROM users WHERE phone = '+79000000001'", Long.class));
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        for (long id : createdOrders) {
            jdbc.update("DELETE FROM order_status_events WHERE order_id = ?", id);
            jdbc.update("DELETE FROM orders WHERE id = ?", id);
        }
        for (long id : createdPlaces) {
            jdbc.update("DELETE FROM places WHERE id = ?", id);
        }
    }

    @Test
    void statusEventsAreVisibleInOrderAcrossPages() throws Exception {
        String cursor = latestCursor();
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        update(id, START_COOKING_REQUEST).andExpect(status().isOk());
        update(id, cancellation(CancellationReason.OUT_OF_STOCK)).andExpect(status().isOk());

        var firstPage = mvc.perform(eventFeed().param("cursor", cursor).param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[0].status").value("COOKING"))
                .andExpect(jsonPath("$.events[0].order_id").value(id))
                .andExpect(jsonPath("$.has_more").value(true))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String next = JsonPath.read(firstPage, NEXT_CURSOR);
        mvc.perform(eventFeed().param("cursor", next))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[0].status").value("CANCELLED"))
                .andExpect(jsonPath("$.events[0].cancellation_reason").value("OUT_OF_STOCK"))
                .andExpect(jsonPath("$.has_more").value(false));
    }

    @Test
    void cursorAheadOfJournalReturnsAnExplicitConflict() throws Exception {
        long latest = requireNonNull(
                jdbc.queryForObject("SELECT last_event_id FROM order_status_event_cursor WHERE id = 1", Long.class));

        mvc.perform(eventFeed().param("cursor", Long.toString(latest + 1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(ERROR_CODE).value("ORDER_EVENT_CURSOR_AHEAD"));
    }

    @Test
    void cursorIsRejectedAfterJournalPositionIsReused() throws Exception {
        long first = insertOrder(own, OrderStatus.ACCEPTED);
        update(first, START_COOKING_REQUEST).andExpect(status().isOk());
        String oldCursor = latestCursor();
        long reusedPosition = Long.parseLong(oldCursor.split(":", 2)[0]);

        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            jdbc.update("DELETE FROM order_status_events WHERE order_id = ?", first);
            jdbc.update("UPDATE order_status_event_cursor SET last_event_id = ? WHERE id = 1", reusedPosition - 1);
        });
        long replacement = insertOrder(own, OrderStatus.ACCEPTED);
        update(replacement, START_COOKING_REQUEST).andExpect(status().isOk());
        String replacementCursor = latestCursor();
        assertThat(replacementCursor).startsWith(reusedPosition + ":").isNotEqualTo(oldCursor);
        update(replacement, cancellation(CancellationReason.OUT_OF_STOCK)).andExpect(status().isOk());

        mvc.perform(eventFeed().param("cursor", oldCursor))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(ERROR_CODE).value("ORDER_EVENT_CURSOR_STALE"));
        mvc.perform(eventFeed().param("cursor", replacementCursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[0].status").value("CANCELLED"));
    }

    private String latestCursor() throws Exception {
        var response = mvc.perform(eventFeed())
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(response, NEXT_CURSOR);
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder eventFeed() {
        return get("/internal/v1/order-events").header("X-Integration-Token", EVENTS_TOKEN);
    }

    @Test
    void laterEventCannotBecomeVisibleBeforeEarlierCommit() throws Exception {
        long first = insertOrder(own, OrderStatus.ACCEPTED);
        long second = insertOrder(own, OrderStatus.ACCEPTED);
        var firstWritten = new CountDownLatch(1);
        var commitFirst = new CountDownLatch(1);
        var secondWritten = new CountDownLatch(1);
        var commitSecond = new CountDownLatch(1);

        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstWrite = executor.submit(() -> transitionBeforeCommit(first, firstWritten, commitFirst));
            try {
                assertThat(firstWritten.await(10, TimeUnit.SECONDS)).isTrue();
                var secondWrite = executor.submit(() -> transitionBeforeCommit(second, secondWritten, commitSecond));
                awaitBlocked(1, "%UPDATE order_status_event_cursor%", "%");
                assertThat(eventOrderIds(first, second)).isEmpty();

                commitFirst.countDown();
                firstWrite.get(10, TimeUnit.SECONDS);
                assertThat(secondWritten.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(eventOrderIds(first, second)).containsExactly(first);

                commitSecond.countDown();
                secondWrite.get(10, TimeUnit.SECONDS);
                assertThat(eventOrderIds(first, second)).containsExactly(first, second);
            } finally {
                commitFirst.countDown();
                commitSecond.countDown();
            }
        }
    }

    private void transitionBeforeCommit(long id, CountDownLatch written, CountDownLatch commit) {
        authenticate(EmployeeRole.COOK, own);
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
                service.updateStatus(id, OrderStatus.COOKING, null, null);
                written.countDown();
                try {
                    assertThat(commit.await(15, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            });
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private List<Long> eventOrderIds(long first, long second) {
        return jdbc.queryForList(
                "SELECT order_id FROM order_status_events WHERE order_id IN (?, ?) ORDER BY event_id",
                Long.class,
                first,
                second);
    }

    @Test
    void fullChainPersistsServerTimesAndReturnsUnchangedOrderSnapshot() throws Exception {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        String itemsBefore = itemsSnapshot(id);
        Instant cooking = NOW.plusNanos(123456000);
        clock.set(NOW.plusNanos(123456789));
        update(id, START_COOKING_REQUEST)
                .andExpect(status().isOk())
                .andExpect(content()
                        .json(expectedOrder(id, OrderStatus.COOKING, cooking, null, null), JsonCompareMode.STRICT));
        assertThat(time(id, "cooking_started_at")).isEqualTo(cooking);

        Instant ready = NOW.plusSeconds(300).plusNanos(654321000);
        clock.set(ready.plusNanos(789));
        update(id, "{\"status\":\"READY\"}")
                .andExpect(status().isOk())
                .andExpect(content()
                        .json(expectedOrder(id, OrderStatus.READY, cooking, ready, null), JsonCompareMode.STRICT));
        assertThat(time(id, "ready_at")).isEqualTo(ready);

        Instant completed = NOW.plusSeconds(600);
        clock.set(completed);
        update(id, "{\"status\":\"COMPLETED\"}")
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content()
                        .json(
                                expectedOrder(id, OrderStatus.COMPLETED, cooking, ready, completed),
                                JsonCompareMode.STRICT));
        assertThat(time(id, "cooking_started_at")).isEqualTo(cooking);
        assertThat(time(id, "ready_at")).isEqualTo(ready);
        assertThat(time(id, "completed_at")).isEqualTo(completed);
        assertThat(time(id, "created_at")).isEqualTo(CREATED);
        assertThat(itemsSnapshot(id)).isEqualTo(itemsBefore);
    }

    @ParameterizedTest
    @CsvSource({
        "ACCEPTED,OUT_OF_STOCK",
        "COOKING,OUT_OF_STOCK",
        "READY,OUT_OF_STOCK",
        "ACCEPTED,KITCHEN_OVERLOADED",
        "COOKING,KITCHEN_OVERLOADED",
        "READY,KITCHEN_OVERLOADED",
        "ACCEPTED,TECHNICAL_FAILURE",
        "COOKING,TECHNICAL_FAILURE",
        "READY,TECHNICAL_FAILURE",
        "ACCEPTED,CLIENT_CANCELLED"
    })
    void cancellationPersistsReasonCommentAndOnlyCancellationTime(OrderStatus current, CancellationReason reason)
            throws Exception {
        long id = insertOrder(own, current);
        Instant cooking = time(id, "cooking_started_at");
        Instant ready = time(id, "ready_at");
        String itemsBefore = itemsSnapshot(id);
        update(
                        id,
                        "{\"cancellation_comment\":\"Закончился лаваш\",\"cancellation_reason\":\"" + reason
                                + "\",\"status\":\"CANCELLED\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancellation_reason").value(reason.name()))
                .andExpect(jsonPath("$.cancellation_comment").value("Закончился лаваш"))
                .andExpect(jsonPath("$.cancelled_at").value(NOW.toString()));
        assertThat(time(id, "cancelled_at")).isEqualTo(NOW);
        assertThat(time(id, "cooking_started_at")).isEqualTo(cooking);
        assertThat(time(id, "ready_at")).isEqualTo(ready);
        assertThat(time(id, "completed_at")).isNull();
        assertThat(jdbc.queryForObject("SELECT cancellation_reason FROM orders WHERE id = ?", String.class, id))
                .isEqualTo(reason.name());
        assertThat(jdbc.queryForObject("SELECT cancellation_comment FROM orders WHERE id = ?", String.class, id))
                .isEqualTo("Закончился лаваш");
        assertThat(itemsSnapshot(id)).isEqualTo(itemsBefore);
    }

    @ParameterizedTest
    @CsvSource({
        "ACCEPTED,CLIENT_NO_SHOW",
        "COOKING,CLIENT_NO_SHOW",
        "COOKING,CLIENT_CANCELLED",
        "READY,CLIENT_CANCELLED"
    })
    void knownReasonForWrongStageReturnsConflictWithoutChanges(OrderStatus current, CancellationReason reason)
            throws Exception {
        long id = insertOrder(own, current);
        String before = orderSnapshot(id);
        update(id, cancellation(reason))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(ERROR_CODE).value("CANCELLATION_NOT_ALLOWED"));
        assertThat(orderSnapshot(id)).isEqualTo(before);
    }

    @Test
    void noShowUsesUfaDayOfReadinessEvenWhenCancelledLater() throws Exception {
        long id = insertOrder(own, OrderStatus.READY);
        jdbc.update("UPDATE orders SET ready_at = '2026-11-08T19:00Z' WHERE id = ?", id);
        clock.set(Instant.parse("2026-11-09T19:00:00Z"));
        update(id, cancellation(CancellationReason.CLIENT_NO_SHOW)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT no_show_date FROM orders WHERE id = ?", String.class, id))
                .isEqualTo("2026-11-09");
    }

    @Test
    void noShowRequiresReadyTimestampAndExactThirtyMinutes() throws Exception {
        long id = insertOrder(own, OrderStatus.READY);
        jdbc.update("UPDATE orders SET ready_at = NULL WHERE id = ?", id);
        String before = orderSnapshot(id);
        update(id, cancellation(CancellationReason.CLIENT_NO_SHOW)).andExpect(status().isConflict());
        assertThat(orderSnapshot(id)).isEqualTo(before);
        jdbc.update("UPDATE orders SET ready_at = ? WHERE id = ?", Timestamp.from(NOW), id);
        clock.set(NOW.plusSeconds(1800).minusNanos(1000));
        before = orderSnapshot(id);
        update(id, cancellation(CancellationReason.CLIENT_NO_SHOW))
                .andExpect(status().isConflict())
                .andExpect(jsonPath(ERROR_CODE).value("CANCELLATION_NOT_ALLOWED"));
        assertThat(orderSnapshot(id)).isEqualTo(before);
        clock.set(NOW.plusSeconds(1800));
        update(id, cancellation(CancellationReason.CLIENT_NO_SHOW))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancellation_comment").value((Object) null));
        assertThat(time(id, "cancelled_at")).isEqualTo(NOW.plusSeconds(1800));
    }

    @ParameterizedTest
    @CsvSource({
        "ACCEPTED,READY",
        "ACCEPTED,COMPLETED",
        "COOKING,COMPLETED",
        "READY,COOKING",
        "COOKING,COOKING",
        "COMPLETED,COMPLETED",
        "CANCELLED,COOKING",
        "CREATED,COOKING"
    })
    void forbiddenTransitionReturnsConflictWithoutChanges(OrderStatus current, OrderStatus target) throws Exception {
        long id = insertOrder(own, current);
        String before = orderSnapshot(id);
        update(id, "{\"status\":\"" + target + "\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath(ERROR_CODE).value("ORDER_STATUS_TRANSITION_NOT_ALLOWED"));
        assertThat(orderSnapshot(id)).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "{",
                "[]",
                "null",
                "{}",
                "{\"status\":null}",
                "{\"status\":\"UNKNOWN\"}",
                "{\"status\":\"ACCEPTED\"}",
                "{\"status\":\"CREATED\"}",
                "{\"status\":2}",
                "{\"status\":true}",
                "{\"status\":\"CANCELLED\"}",
                "{\"status\":\"CANCELLED\",\"cancellation_reason\":null}",
                "{\"status\":\"CANCELLED\",\"cancellation_reason\":\"UNKNOWN\"}",
                "{\"status\":\"CANCELLED\",\"cancellation_reason\":0}",
                "{\"status\":\"CANCELLED\",\"cancellation_reason\":\"OUT_OF_STOCK\",\"cancellation_comment\":5}",
                "{\"status\":\"CANCELLED\",\"cancellation_reason\":\"OUT_OF_STOCK\",\"cancellation_comment\":{}}",
                "{\"status\":\"COOKING\",\"cancellation_reason\":null}",
                "{\"cancellation_comment\":null,\"status\":\"COOKING\"}",
                "{\"status\":\"COOKING\",\"cancellation_comment\":null}",
                "{\"status\":\"COOKING\",\"cancellation_reason\":\"OUT_OF_STOCK\"}"
            })
    void invalidBodyReturnsValidationErrorWithoutChanges(String body) throws Exception {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        String before = orderSnapshot(id);
        update(id, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE).value("VALIDATION_ERROR"));
        assertThat(orderSnapshot(id)).isEqualTo(before);
    }

    @Test
    void clientCannotChooseTransitionTime() throws Exception {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        update(id, "{\"status\":\"COOKING\",\"cooking_started_at\":\"2000-01-01T00:00:00Z\"}")
                .andExpect(status().isOk());
        assertThat(time(id, "cooking_started_at")).isEqualTo(NOW);
    }

    @Test
    void statusResponseUsesNoHibernateStatements() throws Exception {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            update(id, START_COOKING_REQUEST)
                    .andExpect(status().isOk())
                    .andExpect(content()
                            .json(expectedOrder(id, OrderStatus.COOKING, NOW, null, null), JsonCompareMode.STRICT));
            assertThat(statistics.getPrepareStatementCount()).isZero();
        } finally {
            statistics.setStatisticsEnabled(false);
            statistics.clear();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "😀"})
    void cancellationAcceptsFiveHundredUnicodeCodePoints(String character) throws Exception {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        String comment = character.repeat(500);
        update(id, cancellationWithComment(comment))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancellation_comment").value(comment));
        assertThat(jdbc.queryForObject("SELECT cancellation_comment FROM orders WHERE id = ?", String.class, id))
                .isEqualTo(comment);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "😀"})
    void cancellationRejectsMoreThanFiveHundredUnicodeCodePoints(String character) throws Exception {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        String before = orderSnapshot(id);
        update(id, cancellationWithComment(character.repeat(501)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath(ERROR_CODE).value("VALIDATION_ERROR"));
        assertThat(orderSnapshot(id)).isEqualTo(before);
    }

    private static String cancellationWithComment(String comment) {
        return "{\"status\":\"CANCELLED\",\"cancellation_reason\":\"OUT_OF_STOCK\",\"cancellation_comment\":\""
                + comment + "\"}";
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    void optionalCancellationCommentIsSavedWithoutTrimming(String comment) throws Exception {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        String value = comment == null ? "null" : "\"" + comment + "\"";
        update(
                        id,
                        "{\"status\":\"CANCELLED\",\"cancellation_reason\":\"OUT_OF_STOCK\",\"cancellation_comment\":"
                                + value + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancellation_comment").value(comment));
        assertThat(jdbc.queryForObject("SELECT cancellation_comment FROM orders WHERE id = ?", String.class, id))
                .isEqualTo(comment);
    }

    @ParameterizedTest
    @EnumSource(EmployeeRole.class)
    void cookAndManagerCanOperateOnlyTheirPlace(EmployeeRole role) throws Exception {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        long other = insertOrder(foreign, OrderStatus.ACCEPTED);
        String foreignBefore = orderSnapshot(other);
        mvc.perform(employeeRequest(id, START_COOKING_REQUEST, role)).andExpect(status().isOk());
        mvc.perform(employeeRequest(other, START_COOKING_REQUEST, role))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(ERROR_CODE).value("ACCESS_DENIED"));
        mvc.perform(employeeRequest(Long.MAX_VALUE, START_COOKING_REQUEST, role))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath(ERROR_CODE).value("RESOURCE_NOT_FOUND"));
        assertThat(orderSnapshot(other)).isEqualTo(foreignBefore);
    }

    @Test
    void endpointRequiresEmployeeJwtAndServiceAlsoChecksAccess() throws Exception {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        String before = orderSnapshot(id);
        mvc.perform(request(id, START_COOKING_REQUEST)).andExpect(status().isUnauthorized());
        mvc.perform(request(id, START_COOKING_REQUEST).header(HttpHeaders.AUTHORIZATION, "Bearer broken"))
                .andExpect(status().isUnauthorized());
        String customer = tokens.issue("customer", Map.of("role", "ROLE_CUSTOMER", "user_id", user, "name", "Клиент"));
        mvc.perform(request(id, START_COOKING_REQUEST).header(HttpHeaders.AUTHORIZATION, "Bearer " + customer))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath(ERROR_CODE).value("ACCESS_DENIED"));
        assertThatThrownBy(() -> service.updateStatus(id, OrderStatus.COOKING, null, null))
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
        authenticate(EmployeeRole.COOK, foreign);
        assertThatThrownBy(() -> service.updateStatus(id, OrderStatus.COOKING, null, null))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(orderSnapshot(id)).isEqualTo(before);
    }

    @Test
    void rollbackDoesNotLeaveStatusOrTimestampChanges() {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        String before = orderSnapshot(id);
        authenticate(EmployeeRole.COOK, own);
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            assertThat(service.updateStatus(id, OrderStatus.COOKING, null, null).status())
                    .isEqualTo(OrderStatus.COOKING);
            assertThat(time(id, "cooking_started_at")).isEqualTo(NOW);
            transaction.setRollbackOnly();
        });
        assertThat(orderSnapshot(id)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_status_events WHERE order_id = ?", Long.class, id))
                .isZero();
    }

    @Test
    void repeatedReadSeesTransitionAndUnrelatedManagedEntityStillFlushes() {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        authenticate(EmployeeRole.COOK, own);
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            var previous = orders.findByIdAndPlaceId(id, own).orElseThrow();
            var place = entityManager.find(PlaceEntity.class, own);
            var result = service.updateStatus(id, OrderStatus.COOKING, null, null);
            assertThat(result.status()).isEqualTo(OrderStatus.COOKING);
            assertThat(previous.status()).isEqualTo(OrderStatus.ACCEPTED);
            assertThat(orders.findByIdAndPlaceId(id, own)).hasValueSatisfying(order -> {
                assertThat(order.status()).isEqualTo(OrderStatus.COOKING);
                assertThat(order.cookingStartedAt()).isEqualTo(NOW);
            });
            assertThat(entityManager.contains(place)).isTrue();
            place.applyState(new PlaceState(PlaceStatus.PAUSED, NOW.plusSeconds(60), NOW));
        });
        assertThat(jdbc.queryForObject("SELECT status FROM places WHERE id = ?", String.class, own))
                .isEqualTo("PAUSED");
    }

    @Test
    void validatesLockedDatabaseStateAfterAnEarlierReadInSameTransaction() {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        authenticate(EmployeeRole.COOK, own);
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            assertThat(orders.findByIdAndPlaceId(id, own))
                    .hasValueSatisfying(order -> assertThat(order.status()).isEqualTo(OrderStatus.ACCEPTED));
            jdbc.update(
                    "UPDATE orders SET status = 'COOKING', cooking_started_at = ? WHERE id = ?",
                    Timestamp.from(NOW),
                    id);
            assertThatThrownBy(() ->
                            service.updateStatus(id, OrderStatus.CANCELLED, CancellationReason.CLIENT_CANCELLED, null))
                    .isInstanceOfSatisfying(
                            ApiException.class,
                            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.CANCELLATION_NOT_ALLOWED));
            assertThat(time(id, "cancelled_at")).isNull();
            transaction.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, id))
                .isEqualTo("ACCEPTED");
    }

    @Test
    void duplicateConcurrentTransitionHasOnlyOneSuccess() throws Exception {
        long id = insertOrder(own, OrderStatus.ACCEPTED);
        try (var executor = Executors.newFixedThreadPool(2);
                var connection = dataSource.getConnection()) {
            lock(connection, id);
            var firstRequest = employeeRequest(id, START_COOKING_REQUEST, EmployeeRole.COOK);
            var secondRequest = employeeRequest(id, START_COOKING_REQUEST, EmployeeRole.MANAGER);
            var first = executor.submit(
                    () -> mvc.perform(firstRequest).andReturn().getResponse().getStatus());
            var second = executor.submit(
                    () -> mvc.perform(secondRequest).andReturn().getResponse().getStatus());
            awaitBlocked(2);
            connection.commit();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(time(id, "cooking_started_at")).isEqualTo(NOW);
        }
    }

    @Test
    void concurrentCompletionAndCancellationCannotBothSucceed() throws Exception {
        long id = insertOrder(own, OrderStatus.READY);
        try (var executor = Executors.newFixedThreadPool(2);
                var connection = dataSource.getConnection()) {
            lock(connection, id);
            var completeRequest = employeeRequest(id, "{\"status\":\"COMPLETED\"}", EmployeeRole.COOK);
            var cancelRequest =
                    employeeRequest(id, cancellation(CancellationReason.TECHNICAL_FAILURE), EmployeeRole.MANAGER);
            var complete = executor.submit(
                    () -> mvc.perform(completeRequest).andReturn().getResponse().getStatus());
            var cancel = executor.submit(
                    () -> mvc.perform(cancelRequest).andReturn().getResponse().getStatus());
            awaitBlocked(2);
            connection.commit();
            assertThat(List.of(complete.get(10, TimeUnit.SECONDS), cancel.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(List.of(time(id, "completed_at") == null, time(id, "cancelled_at") == null))
                    .containsExactlyInAnyOrder(true, false);
        }
    }

    @Test
    void noShowUsesTimeAfterWaitingForOrderLock() throws Exception {
        long id = insertOrder(own, OrderStatus.READY);
        jdbc.update("UPDATE orders SET ready_at = ? WHERE id = ?", Timestamp.from(NOW), id);
        clock.set(NOW.plusSeconds(1799));
        try (var executor = Executors.newSingleThreadExecutor();
                var connection = dataSource.getConnection()) {
            lock(connection, id);
            var request = employeeRequest(id, cancellation(CancellationReason.CLIENT_NO_SHOW), EmployeeRole.COOK);
            var result = executor.submit(
                    () -> mvc.perform(request).andReturn().getResponse().getStatus());
            awaitBlocked(1);
            clock.set(NOW.plusSeconds(1800));
            connection.commit();
            assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(time(id, "cancelled_at")).isEqualTo(NOW.plusSeconds(1800));
        }
    }

    private long insertPlace() {
        long id = requireNonNull(jdbc.queryForObject("""
				INSERT INTO places (name, address, status, opening_time, closing_time, created_at)
				VALUES ('Тест статуса заказа', 'Тестовый адрес', 'CLOSED', '10:00', '22:00', ?) RETURNING id
				""", Long.class, Timestamp.from(CREATED)));
        createdPlaces.add(id);
        return id;
    }

    private long insertOrder(long placeId, OrderStatus initial) {
        boolean started = initial == OrderStatus.COOKING
                || initial == OrderStatus.READY
                || initial == OrderStatus.COMPLETED
                || initial == OrderStatus.CANCELLED;
        boolean ready =
                initial == OrderStatus.READY || initial == OrderStatus.COMPLETED || initial == OrderStatus.CANCELLED;
        long id = requireNonNull(jdbc.queryForObject(
                """
				INSERT INTO orders (user_id, customer_name, place_id, total_amount, status, order_type, created_at,
				                    cooking_started_at, ready_at, completed_at, cancelled_at, cancellation_reason)
				VALUES (?, 'Имя из заказа', ?, 500.20, ?, 'PICKUP', ?, ?, ?, ?, ?, ?) RETURNING id
				""",
                Long.class,
                user,
                placeId,
                initial.name(),
                Timestamp.from(CREATED),
                started ? Timestamp.from(NOW.minusSeconds(1200)) : null,
                ready ? Timestamp.from(NOW.minusSeconds(600)) : null,
                initial == OrderStatus.COMPLETED ? Timestamp.from(NOW.minusSeconds(60)) : null,
                initial == OrderStatus.CANCELLED ? Timestamp.from(NOW.minusSeconds(60)) : null,
                initial == OrderStatus.CANCELLED ? "OUT_OF_STOCK" : null));
        createdOrders.add(id);
        jdbc.update("""
				INSERT INTO order_items (order_id, menu_item_id, dish_name, base_price, quantity, subtotal, modifiers_snapshot)
				VALUES (?, NULL, 'Снимок шаурмы', 250.00, 2, 500.20,
				        '[{"type":"ADDON","name":"Соус","price":0.10},{"type":"EXCLUSION","name":"Без лука","price":0.00}]'::jsonb)
				""", id);
        return id;
    }

    private String expectedOrder(long id, OrderStatus status, Instant cooking, Instant ready, Instant completed) {
        return """
				{"order_id":%d,"place_id":%d,"created_at":"%s","cooking_started_at":%s,
				 "ready_at":%s,"completed_at":%s,"cancelled_at":null,"cancellation_reason":null,"cancellation_comment":null,
				 "status":"%s","order_type":"PICKUP","customer_name":"Имя из заказа","total_amount":500.20,
				 "items":[{"menu_item_id":null,"dish_name":"Снимок шаурмы","base_price":250.00,"quantity":2,"subtotal":500.20,
				           "modifiers_snapshot":[{"type":"ADDON","name":"Соус","price":0.10},
				                                 {"type":"EXCLUSION","name":"Без лука","price":0.00}]}]}
				""".formatted(id, own, CREATED, jsonTime(cooking), jsonTime(ready), jsonTime(completed), status);
    }

    private String jsonTime(Instant time) {
        return time == null ? "null" : "\"" + time + "\"";
    }

    private Instant time(long orderId, String column) {
        OffsetDateTime value =
                jdbc.queryForObject("SELECT " + column + " FROM orders WHERE id = ?", OffsetDateTime.class, orderId);
        return value == null ? null : value.toInstant();
    }

    private String orderSnapshot(long id) {
        return jdbc.queryForObject("SELECT to_jsonb(o)::text FROM orders o WHERE id = ?", String.class, id);
    }

    private String itemsSnapshot(long id) {
        return jdbc.queryForObject(
                "SELECT jsonb_agg(to_jsonb(i) ORDER BY id)::text FROM order_items i WHERE order_id = ?",
                String.class,
                id);
    }

    private String cancellation(CancellationReason reason) {
        return "{\"status\":\"CANCELLED\",\"cancellation_reason\":\"" + reason + "\"}";
    }

    private ResultActions update(long id, String body) throws Exception {
        return mvc.perform(employeeRequest(id, body, EmployeeRole.COOK));
    }

    private MockHttpServletRequestBuilder request(long id, String body) {
        return patch("/api/v1/kitchen/orders/{id}/status", id)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private MockHttpServletRequestBuilder employeeRequest(long id, String body, EmployeeRole role) {
        String token = tokens.issue(
                "test-employee",
                Map.of("employee_id", 1L, "role", role.name(), "place_id", own, "full_name", "Сотрудник"));
        return request(id, body).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private void authenticate(EmployeeRole role, long placeId) {
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        new EmployeePrincipal(1L, role, placeId, "Сотрудник"),
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + role.name()))));
    }

    private void lock(Connection connection, long id) throws Exception {
        connection.setAutoCommit(false);
        try (var statement = connection.prepareStatement("SELECT id FROM orders WHERE id = ? FOR UPDATE")) {
            statement.setLong(1, id);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new AssertionError("Заказ для блокировки не найден, id=" + id);
                }
            }
        }
    }

    private void awaitBlocked(int count) throws Exception {
        awaitBlocked(count, "%orders%", "%FOR UPDATE%");
    }

    private void awaitBlocked(int count, String queryFragment, String lockFragment) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            int blocked = requireNonNull(jdbc.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() "
                            + "AND wait_event_type = 'Lock' AND query ILIKE ? AND query ILIKE ?",
                    Integer.class,
                    queryFragment,
                    lockFragment));
            if (blocked >= count) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("Операции не дождались блокировки заказа");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {
        @Bean
        MutableClock mutableClock() {
            return new MutableClock(NOW);
        }

        @Bean
        @Primary
        Clock testClock(MutableClock mutableClock) {
            return Clock.tick(mutableClock, Duration.ofNanos(1_000));
        }
    }
}
