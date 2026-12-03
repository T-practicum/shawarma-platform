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
import shawarma.common.security.JwtTokenIssuer;
import shawarma.support.PostgresTestConfiguration;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"persistence-test", "security-test"})
@Import(PostgresTestConfiguration.class)
@Transactional
class CustomerPlaceReviewIntegrationTest {

    private static final String REVIEWS = "/api/v1/places/{placeId}/reviews";
    private static final Instant REVIEWED_AT = Instant.parse("2026-11-08T07:00:00.123456Z");
    private static final String READER_PHONE = "+79000005541";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtTokenIssuer tokens;

    @Autowired
    private ObjectMapper json;

    @Test
    void listsReviewsFromOtherCustomersWithoutExposingOrderOrAuthorData() throws Exception {
        long place = insertPlace();
        long otherPlace = insertPlace();
        String reader = customerToken();
        long firstAuthor = insertCustomer("+79000005542");
        long secondAuthor = insertCustomer("+79000005543");
        insertReview(insertOrder(place, firstAuthor), firstAuthor, place, REVIEWED_AT, 5, "Всё понравилось");
        insertReview(insertOrder(place, secondAuthor), secondAuthor, otherPlace, REVIEWED_AT.plusSeconds(30), 4, null);
        insertReview(
                insertOrder(otherPlace, firstAuthor),
                firstAuthor,
                place,
                REVIEWED_AT.plusSeconds(60),
                2,
                "Отзыв на заказ другой точки");

        mvc.perform(customerReviews(place, reader))
                .andExpect(status().isOk())
                .andExpect(content()
                        .json("""
						{"items":[{"rating":4,"comment":null,"created_at":"%s"},
						          {"rating":5,"comment":"Всё понравилось","created_at":"%s"}],"next_cursor":null}
						""".formatted(REVIEWED_AT.plusSeconds(30), REVIEWED_AT), JsonCompareMode.STRICT));
    }

    @Test
    void pagesByReviewIdWhenTimestampsMatch() throws Exception {
        long place = insertPlace();
        String reader = customerToken();
        long author = insertCustomer("+79000005542");
        long olderOrder = insertOrder(place, author);
        long newerOrder = insertOrder(place, author);
        insertReview(newerOrder, author, place, REVIEWED_AT, 4, null);
        insertReview(olderOrder, author, place, REVIEWED_AT, 5, "Опубликован позже");

        String firstPage = mvc.perform(customerReviews(place, reader).param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].rating").value(5))
                .andExpect(jsonPath("$.next_cursor").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = json.readTree(firstPage).get("next_cursor").asString();

        mvc.perform(customerReviews(place, reader).param("limit", "1").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(content().json("""
						{"items":[{"rating":4,"comment":null,"created_at":"%s"}],"next_cursor":null}
						""".formatted(REVIEWED_AT), JsonCompareMode.STRICT));
    }

    @Test
    void distinguishesEmptyPageFromUnknownPlace() throws Exception {
        String reader = customerToken();
        mvc.perform(customerReviews(insertPlace(), reader))
                .andExpect(status().isOk())
                .andExpect(content().json("""
						{"items":[],"next_cursor":null}
						""", JsonCompareMode.STRICT));
        mvc.perform(customerReviews(Long.MAX_VALUE, reader))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void requiresCustomerToken() throws Exception {
        long place = insertPlace();
        String manager = tokens.issue(
                "manager", Map.of("employee_id", 1L, "role", "MANAGER", "place_id", place, "full_name", "Менеджер"));
        mvc.perform(get(REVIEWS, place))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_FAILED"));
        mvc.perform(get(REVIEWS, place).header(HttpHeaders.AUTHORIZATION, "Bearer " + manager))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void rejectsInvalidPlaceLimitAndCursor() throws Exception {
        long place = insertPlace();
        String reader = customerToken();
        for (String limit : List.of("0", "101", "invalid")) {
            mvc.perform(customerReviews(place, reader).param("limit", limit))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        mvc.perform(customerReviews(place, reader).param("cursor", "invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(customerReviews("invalid", reader))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    private MockHttpServletRequestBuilder customerReviews(Object place, String token) {
        return get(REVIEWS, place).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private String customerToken() {
        return tokens.issue(
                READER_PHONE,
                Map.of("user_id", insertCustomer(READER_PHONE), "name", "Читатель", "role", "ROLE_CUSTOMER"));
    }

    private long insertPlace() {
        return requireNonNull(jdbc.queryForObject("""
				INSERT INTO places (name, address, status, opening_time, closing_time, created_at)
				VALUES ('Точка с отзывами', 'Адрес', 'CLOSED', '10:00', '22:00', ?) RETURNING id
				""", Long.class, Timestamp.from(REVIEWED_AT.minusSeconds(300))));
    }

    private long insertCustomer(String phone) {
        return requireNonNull(
                jdbc.queryForObject("""
				INSERT INTO users (phone, password_hash, name, created_at)
				VALUES (?, 'unused', 'Клиент', ?) RETURNING id
				""", Long.class, phone, Timestamp.from(REVIEWED_AT.minusSeconds(300))));
    }

    private long insertOrder(long place, long author) {
        return requireNonNull(jdbc.queryForObject(
                """
				INSERT INTO orders (user_id, customer_name, place_id, total_amount, status, created_at, completed_at)
				VALUES (?, 'Клиент', ?, 250.00, 'COMPLETED', ?, ?) RETURNING id
				""",
                Long.class,
                author,
                place,
                Timestamp.from(REVIEWED_AT.minusSeconds(180)),
                Timestamp.from(REVIEWED_AT.minusSeconds(60))));
    }

    private void insertReview(long order, long author, long place, Instant created, int rating, String comment) {
        jdbc.update("""
				INSERT INTO reviews (order_id, user_id, place_id, rating, comment, created_at)
				VALUES (?, ?, ?, ?, ?, ?)
				""", order, author, place, rating, comment, Timestamp.from(created));
    }
}
