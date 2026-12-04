package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.common.security.JwtTokenIssuer;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import(PostgresTestConfiguration.class)
@Transactional
class PlaceReviewIntegrationTest {

    private static final String REVIEWS = "/api/v1/business/places/{placeId}/reviews";
    private static final Instant REVIEWED_AT = Instant.parse("2026-11-08T07:00:00.123456Z");
    private static final String CUSTOMER_PHONE = "+79000005531";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtTokenIssuer tokens;

    @Autowired
    private ObjectMapper json;

    @Test
    void readsOnlyReviewsForOrdersOfTheRequestedPoint() throws Exception {
        long own = insertPlace();
        long other = insertPlace();
        long customer = insertCustomer();
        long ownOrder = insertOrder(own, customer);
        long otherOrder = insertOrder(other, customer);
        insertReview(ownOrder, customer, other, REVIEWED_AT, 5, "Всё понравилось");
        insertReview(otherOrder, customer, own, REVIEWED_AT, 2, "Отзыв другой точки");

        mvc.perform(managerReviews(own))
                .andExpect(status().isOk())
                .andExpect(content().json("""
						{"items":[{"order_id":%d,"rating":5,"comment":"Всё понравилось","created_at":"%s"}],
						 "next_cursor":null}
						""".formatted(ownOrder, REVIEWED_AT), JsonCompareMode.STRICT));
        mvc.perform(managerReviews(other))
                .andExpect(status().isOk())
                .andExpect(content().json("""
						{"items":[{"order_id":%d,"rating":2,"comment":"Отзыв другой точки","created_at":"%s"}],
						 "next_cursor":null}
						""".formatted(otherOrder, REVIEWED_AT), JsonCompareMode.STRICT));
    }

    @Test
    void pagesByReviewDateAndReviewIdEvenWhenANewReviewArrives() throws Exception {
        long place = insertPlace();
        long customer = insertCustomer();
        long recentOrder = insertOrder(place, customer);
        long orderWithLaterReviewId = insertOrder(place, customer);
        long orderWithEarlierReviewId = insertOrder(place, customer);
        insertReview(recentOrder, customer, place, REVIEWED_AT.plusSeconds(60), 5, "Свежий отзыв");
        insertReview(orderWithEarlierReviewId, customer, place, REVIEWED_AT, 4, null);
        insertReview(orderWithLaterReviewId, customer, place, REVIEWED_AT, 3, "Позже по номеру отзыва");

        String firstPage = mvc.perform(managerReviews(place).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].order_id").value(recentOrder))
                .andExpect(jsonPath("$.items[1].order_id").value(orderWithLaterReviewId))
                .andExpect(jsonPath("$.next_cursor").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = json.readTree(firstPage).get("next_cursor").asString();

        insertReview(insertOrder(place, customer), customer, place, REVIEWED_AT.plusSeconds(120), 5, null);

        mvc.perform(managerReviews(place).param("limit", "2").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(
                        content().json("""
						{"items":[{"order_id":%d,"rating":4,"comment":null,"created_at":"%s"}],
						 "next_cursor":null}
						""".formatted(orderWithEarlierReviewId, REVIEWED_AT), JsonCompareMode.STRICT));
    }

    @Test
    void returnsAnEmptyPageWithoutReviews() throws Exception {
        mvc.perform(managerReviews(insertPlace()))
                .andExpect(status().isOk())
                .andExpect(content().json("""
						{"items":[],"next_cursor":null}
						""", JsonCompareMode.STRICT));
    }

    @Test
    void requiresManagerOfTheRequestedPoint() throws Exception {
        long place = insertPlace();
        long otherPlace = insertPlace();
        String customer = tokens.issue(
                CUSTOMER_PHONE, Map.of("user_id", insertCustomer(), "name", "Клиент", "role", "ROLE_CUSTOMER"));
        mvc.perform(get(REVIEWS, place))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_FAILED"));
        for (String token : List.of(
                employeeToken(place, EmployeeRole.COOK), employeeToken(otherPlace, EmployeeRole.MANAGER), customer)) {
            mvc.perform(get(REVIEWS, place).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
    }

    @Test
    void rejectsMalformedPlaceLimitAndCursor() throws Exception {
        long place = insertPlace();
        for (String limit : List.of("0", "101", "invalid")) {
            mvc.perform(managerReviews(place).param("limit", limit))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        mvc.perform(managerReviews(place).param("cursor", "invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(get(REVIEWS, "invalid")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + employeeToken(place, EmployeeRole.MANAGER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    private MockHttpServletRequestBuilder managerReviews(long place) {
        return get(REVIEWS, place)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + employeeToken(place, EmployeeRole.MANAGER));
    }

    private String employeeToken(long place, EmployeeRole role) {
        return tokens.issue(
                "employee",
                Map.of("employee_id", 1L, "role", role.name(), "place_id", place, "full_name", "Сотрудник"));
    }

    private long insertPlace() {
        return requireNonNull(jdbc.queryForObject("""
				INSERT INTO places (name, address, status, opening_time, closing_time, created_at)
				VALUES ('Тест отзывов', 'Адрес', 'CLOSED', '10:00', '22:00', ?) RETURNING id
				""", Long.class, Timestamp.from(REVIEWED_AT.minusSeconds(300))));
    }

    private long insertCustomer() {
        return requireNonNull(
                jdbc.queryForObject("""
				INSERT INTO users (phone, password_hash, name, created_at)
				VALUES (?, 'unused', 'Клиент', ?) RETURNING id
				""", Long.class, CUSTOMER_PHONE, Timestamp.from(REVIEWED_AT.minusSeconds(300))));
    }

    private long insertOrder(long place, long customer) {
        return requireNonNull(jdbc.queryForObject(
                """
				INSERT INTO orders (user_id, customer_name, place_id, total_amount, status, created_at, completed_at)
				VALUES (?, 'Клиент', ?, 250.00, 'COMPLETED', ?, ?) RETURNING id
				""",
                Long.class,
                customer,
                place,
                Timestamp.from(REVIEWED_AT.minusSeconds(180)),
                Timestamp.from(REVIEWED_AT.minusSeconds(60))));
    }

    private void insertReview(long order, long customer, long place, Instant created, int rating, String comment) {
        jdbc.update("""
				INSERT INTO reviews (order_id, user_id, place_id, rating, comment, created_at)
				VALUES (?, ?, ?, ?, ?, ?)
				""", order, customer, place, rating, comment, Timestamp.from(created));
    }
}
