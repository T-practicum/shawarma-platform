package bots;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import bots.channels.Channel;
import bots.channels.ChannelRegistry;
import bots.channels.ChannelRouteService;
import bots.channels.telegram.TelegramChannel;
import bots.channels.telegram.TelegramPolling;
import bots.identity.OneTimeCodes;
import bots.identity.TicketService;
import bots.identity.persistence.TicketRepository.Operation;
import bots.maintenance.GatewayCleanup;
import bots.notifications.BotUpdateService;
import bots.notifications.DeliveryWorker;
import bots.notifications.OrderFeedWorker;
import bots.notifications.persistence.DeliveryQueue;
import bots.web.Failure;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
        properties = {
            "telegram.token=123:test",
            "telegram.name=test_bot",
            "telegram.secret=wh_secret",
            "max.enabled=true",
            "max.token=max-test",
            "max.name=test_max_bot",
            "max.secret=max_secret",
            "app.url=https://example.org",
            "app.support=https://example.org/help",
            "platform.identity=identity",
            "platform.events=events",
            "bots.initial-ms=3600000"
        })
@AutoConfigureMockMvc
@Import(GatewayTest.Database.class)
class GatewayTest {
    @TestConfiguration(proxyBeanMethods = false)
    static class Database {
        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:17.11");
        }
    }

    private static HttpServer server;
    private static final CopyOnWriteArrayList<String> messages = new CopyOnWriteArrayList<>();
    private static volatile String feed;
    private static volatile int sendStatus;
    private static volatile CompletableFuture<Void> maxRequest;
    private static volatile CompletableFuture<Void> maxResponse;
    private static volatile boolean stale;
    private static volatile boolean maxLinked;
    private static volatile boolean loseLinkResponse;
    private static volatile boolean telegramRegistered;
    private static volatile boolean loseRegisterResponse;
    private static volatile String pollRequest;
    private static volatile String menuRequest;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient db;

    @Autowired
    ObjectMapper json;

    @Autowired
    DeliveryWorker worker;

    @Autowired
    OrderFeedWorker orderFeed;

    @Autowired
    DeliveryQueue queue;

    @Autowired
    GatewayCleanup cleanup;

    @Autowired
    TicketService tickets;

    @Autowired
    BotUpdateService updates;

    @Autowired
    org.springframework.web.client.RestClient.Builder http;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Thread::startVirtualThread);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            var headers = exchange.getRequestHeaders();
            String input = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int status = 200;
            String result;
            if (path.equals("/bot123:test/getUpdates")) {
                pollRequest = input;
                result = """
                        {"ok":true,"result":[{"update_id":42,"message":{"chat":{"type":"private","id":42},
                        "from":{"id":42},"date":123,"text":"/start"}}]}
                        """;
            } else if (path.equals("/bot123:test/getChatMenuButton")) {
                result = menuRequest == null ? "{\"ok\":true,\"result\":{\"type\":\"commands\"}}" : """
                          {"ok":true,"result":{"type":"web_app","text":"Открыть приложение","web_app":{"url":"https://example.org/"}}}
                          """;
            } else if (path.equals("/bot123:test/setChatMenuButton")) {
                menuRequest = input;
                result = "{\"ok\":true,\"result\":true}";
            } else if (path.equals("/bot123:test/sendMessage")) {
                messages.add(input);
                status = sendStatus;
                if (status == 429) exchange.getResponseHeaders().set("Retry-After", "45");
                result = status == 429 ? "{\"parameters\":{\"retry_after\":30}}" : "{\"ok\":true}";
            } else if (path.equals("/messages")
                    && "max-test".equals(headers.getFirst("Authorization"))
                    && "user_id=42".equals(exchange.getRequestURI().getQuery())) {
                messages.add(input);
                if (maxResponse != null) {
                    maxRequest.complete(null);
                    maxResponse.orTimeout(10, TimeUnit.SECONDS).join();
                    status = 503;
                    result = "{}";
                } else result = "{\"message\":{}}";
            } else if (path.equals("/internal/v1/order-events")
                    && "events".equals(headers.getFirst("X-Integration-Token"))) {
                if (stale && exchange.getRequestURI().getQuery() != null) {
                    status = 409;
                    result = "{\"code\":\"ORDER_EVENT_CURSOR_STALE\"}";
                    stale = false;
                } else result = feed;
            } else if (path.equals("/internal/v1/order-statuses")
                    && "events".equals(headers.getFirst("X-Integration-Token"))
                    && input.contains("\"user_id\":7")
                    && input.contains("\"order_id\":88")) {
                result = "[{\"order_id\":88,\"status\":\"CANCELLED\",\"cancellation_reason\":\"OUT_OF_STOCK\"}]";
            } else if (path.equals("/internal/v1/external-auth/link")
                    && "identity".equals(headers.getFirst("X-Integration-Token"))
                    && "Bearer buyer".equals(headers.getFirst("Authorization"))
                    && (input.contains("max:42") || input.contains("telegram:42"))) {
                if (input.contains("max:42")) maxLinked = true;
                else telegramRegistered = true;
                if (loseLinkResponse) {
                    status = 503;
                    result = "{}";
                } else {
                    exchange.sendResponseHeaders(204, -1);
                    exchange.close();
                    return;
                }
            } else if (path.equals("/internal/v1/external-auth/owner")
                    && "identity".equals(headers.getFirst("X-Integration-Token"))
                    && input.contains("max:42")) {
                status = maxLinked ? 200 : 404;
                result = maxLinked ? "{\"user_id\":7}" : "{\"code\":\"EXTERNAL_IDENTITY_NOT_LINKED\"}";
            } else if (path.equals("/internal/v1/external-auth/session")
                    && "identity".equals(headers.getFirst("X-Integration-Token"))
                    && ((maxLinked && input.contains("max:42"))
                            || (telegramRegistered && input.contains("telegram:42")))) {
                exchange.getResponseHeaders()
                        .set("Set-Cookie", "shawarma_customer_refresh=" + "b".repeat(43) + "; Path=/; HttpOnly");
                result = "{\"access_token\":\"buyer\",\"token_type\":\"Bearer\",\"expires_in\":600}";
            } else if (path.equals("/internal/v1/external-auth/session")
                    && "identity".equals(headers.getFirst("X-Integration-Token"))) {
                status = 404;
                result = "{\"code\":\"EXTERNAL_IDENTITY_NOT_LINKED\"}";
            } else if (path.equals("/internal/v1/external-auth/register")
                    && "identity".equals(headers.getFirst("X-Integration-Token"))
                    && (input.contains("telegram:42") || input.contains("max:42"))) {
                boolean max = input.contains("max:42");
                if (max ? maxLinked : telegramRegistered) {
                    status = 409;
                    result = "{\"code\":\"EXTERNAL_IDENTITY_CONFLICT\"}";
                } else {
                    if (max) maxLinked = true;
                    else telegramRegistered = true;
                    if (loseRegisterResponse) {
                        status = 503;
                        result = "{}";
                    } else {
                        status = 201;
                        exchange.getResponseHeaders()
                                .set(
                                        "Set-Cookie",
                                        "shawarma_customer_refresh=" + "a".repeat(43) + "; Path=/; HttpOnly");
                        result = "{\"access_token\":\"buyer\",\"token_type\":\"Bearer\",\"expires_in\":600}";
                    }
                }
            } else if (path.equals("/api/v1/auth/me")
                    && !headers.containsKey("X-Integration-Token")
                    && "Bearer buyer".equals(headers.getFirst("Authorization"))) {
                result = "{\"user_id\":7}";
            } else if (path.equals("/api/v1/orders/88")
                    && !headers.containsKey("X-Integration-Token")
                    && "Bearer buyer".equals(headers.getFirst("Authorization"))) {
                result = "{\"order_id\":88,\"status\":\"COOKING\"}";
            } else {
                status = 404;
                result = "{}";
            }
            byte[] body = result.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        registry.add("platform.url", () -> base);
        registry.add("telegram.url", () -> base);
        registry.add("max.url", () -> base);
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    @BeforeEach
    void reset() {
        db.sql("TRUNCATE inbox,feed,deliveries,subscriptions,order_states,tickets,routes,pairings")
                .update();
        messages.clear();
        stale = false;
        maxLinked = false;
        loseLinkResponse = false;
        telegramRegistered = false;
        loseRegisterResponse = false;
        sendStatus = 200;
        db.sql("UPDATE delivery_control SET paused=false").update();
        feed = "{\"events\":[],\"next_cursor\":\"0\",\"has_more\":false}";
        orderFeed.poll();
    }

    @Test
    void cleanupExpiresOnlyInactiveTerminalSubscriptionsAndKeepsCancellationHistory() {
        db.sql("INSERT INTO routes(subject,user_id) VALUES ('telegram:42',7)").update();
        db.sql("""
                INSERT INTO order_states(order_id,status,updated_at) VALUES
                    (1,'COMPLETED',now()-interval '31 days'),
                    (2,'CANCELLED',now()-interval '31 days'),
                    (3,'READY',now()-interval '31 days'),
                    (4,'COMPLETED',now()-interval '29 days'),
                    (5,'CANCELLED',now()-interval '31 days'),
                    (6,'COMPLETED',now()-interval '31 days')
                """).update();
        db.sql("INSERT INTO subscriptions SELECT order_id,7,'telegram:42' FROM order_states")
                .update();
        db.sql("""
                INSERT INTO deliveries(job_key,order_id,state,lease_id,due_at) VALUES
                    ('2:CANCELLED',2,'SENT',NULL,now()),
                    ('5:CANCELLED',5,'PENDING',NULL,now()),
                    ('6:READY',6,'CANCELLED',gen_random_uuid(),now()+interval '1 minute')
                """).update();

        cleanup.cleanup();

        assertThat(db.sql("SELECT order_id FROM subscriptions")
                        .query(Long.class)
                        .list())
                .containsExactlyInAnyOrder(3L, 4L, 5L, 6L);
        assertThat(db.sql("SELECT order_id FROM order_states").query(Long.class).list())
                .containsExactlyInAnyOrder(2L, 3L, 4L, 5L, 6L);
        assertThat(db.sql("SELECT state FROM deliveries WHERE order_id=2")
                        .query(String.class)
                        .single())
                .isEqualTo("SENT");
    }

    private String launch(long timestamp) throws Exception {
        return launch(timestamp, "123:test", 42);
    }

    private String launch(long timestamp, String token, long id) throws Exception {
        String user = "{\"id\":" + id + ",\"first_name\":\"Ира\"}";
        String hash = signature(token, "auth_date=" + timestamp + "\nuser=" + user);
        return "user=" + URLEncoder.encode(user, StandardCharsets.UTF_8) + "&auth_date=" + timestamp + "&hash=" + hash;
    }

    private String maxLaunch(String startParam) throws Exception {
        long timestamp = Instant.now().getEpochSecond();
        String user = "{\"id\":42,\"first_name\":\"Ира + Оля\",\"username\":null,\"language_code\":\"ru\"}";
        String chat = "{\"id\":81,\"type\":\"DIALOG\"}";
        String hash = signature(
                "max-test",
                "auth_date=" + timestamp + "\nchat=" + chat + "\nip=192.0.2.1\nquery_id=test-id\nstart_param="
                        + startParam + "\nuser=" + user);
        return "chat=" + URLEncoder.encode(chat, StandardCharsets.UTF_8)
                + "&ip=192.0.2.1&user=" + URLEncoder.encode(user, StandardCharsets.UTF_8)
                + "&query_id=test-id&start_param=" + startParam + "&auth_date=" + timestamp + "&hash=" + hash;
    }

    private String signature(String token, String canonical) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("WebAppData".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.init(new SecretKeySpec(mac.doFinal(token.getBytes(StandardCharsets.UTF_8)), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
    }

    private String registrationRequest() throws Exception {
        return registrationRequest("TELEGRAM", launch(Instant.now().getEpochSecond()));
    }

    private String registrationRequest(String provider, String data) throws Exception {
        var result = mvc.perform(post("/integrations/v1/auth/miniapp/session")
                        .contentType("application/json")
                        .content("{\"provider\":\"" + provider + "\",\"init_data\":\"" + data + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ACCOUNT_REQUIRED"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn()
                .getResponse();
        String ticket = json.readTree(result.getContentAsByteArray())
                .get("miniapp_ticket")
                .asString();
        return "{\"miniapp_ticket\":\"" + ticket + "\"}";
    }

    private void register() throws Exception {
        String request = registrationRequest();
        mvc.perform(post("/integrations/v1/auth/miniapp/register")
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Set-Cookie"))
                .andExpect(jsonPath("$.access_token").value("buyer"));
        mvc.perform(post("/integrations/v1/auth/miniapp/register")
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isConflict());
    }

    @Test
    void registrationRetriesByOpeningSessionWhenPlatformCommittedBeforeFailure() throws Exception {
        String request = registrationRequest();
        loseRegisterResponse = true;
        String path = "/integrations/v1/auth/miniapp/register";
        mvc.perform(post(path).contentType("application/json").content(request))
                .andExpect(status().isServiceUnavailable());
        assertThat(telegramRegistered).isTrue();
        assertThat(db.sql("SELECT used FROM tickets").query(Boolean.class).single())
                .isFalse();
        mvc.perform(post(path).contentType("application/json").content(request))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Set-Cookie"))
                .andExpect(jsonPath("$.access_token").value("buyer"));
        assertThat(db.sql("SELECT user_id FROM routes WHERE subject='telegram:42'")
                        .query(Long.class)
                        .single())
                .isEqualTo(7L);
    }

    @Test
    void ticketRejectsConcurrentRedemptionAndBindsRetryToFirstAccount() throws Exception {
        String digest = OneTimeCodes.digest(tickets.issue("max:42", "Ира"));
        var entered = new CompletableFuture<Void>();
        var release = new CompletableFuture<Void>();
        var first = CompletableFuture.runAsync(() -> assertThatThrownBy(() ->
                        tickets.redeem(digest, Operation.LINK, 7L, claim -> {
                            entered.complete(null);
                            release.orTimeout(10, TimeUnit.SECONDS).join();
                            throw Failure.unavailable();
                        }))
                .hasMessage("INTEGRATION_UNAVAILABLE"));
        try {
            entered.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> tickets.redeem(digest, Operation.LINK, 7L, claim -> claim))
                    .hasMessage("MINIAPP_TICKET_IN_PROGRESS");
        } finally {
            release.complete(null);
            first.get(10, TimeUnit.SECONDS);
        }
        assertThatThrownBy(() -> tickets.redeem(digest, Operation.LINK, 8L, claim -> claim))
                .hasMessage("MINIAPP_TICKET_IN_PROGRESS");
        var retry = tickets.redeem(digest, Operation.LINK, 7L, claim -> claim);
        assertThat(retry.retry()).isTrue();
        assertThat(retry.subject()).isEqualTo("max:42");
    }

    @Test
    void failedRouteWriteAllowsRetryOfTheSameUpdate() {
        var invalid = new Channel.Update("telegram:123", null, "42", 123, true, Channel.Reply.START);
        assertThatThrownBy(() -> updates.receive(invalid)).isInstanceOf(DataIntegrityViolationException.class);

        var retry = new Channel.Update("telegram:123", "telegram:42", "42", 123, true, Channel.Reply.START);
        updates.receive(retry);
        assertThat(queue.pending()).isEqualTo(1);
    }

    @Test
    void pollingAcknowledgesCommittedUpdatesAndDeduplicatesRetries() {
        var channel = new TelegramChannel(
                "123:test",
                "wh_secret",
                "test_bot",
                "http://127.0.0.1:" + server.getAddress().getPort(),
                "https://example.org",
                "https://example.org/help",
                json,
                http);
        var polling = new TelegramPolling(channel, updates);
        polling.poll();
        assertThat(json.readTree(pollRequest).path("offset").asLong()).isZero();
        polling.poll();
        assertThat(json.readTree(pollRequest).path("offset").asLong()).isEqualTo(43);
        assertThat(db.sql("SELECT count(*) FROM deliveries")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        var orders = json.readTree("""
                {"update_id":43,"message":{"chat":{"type":"private","id":42},"from":{"id":42},"date":124,"text":"Мои заказы"}}
                """);
        assertThat(channel.parseUpdate(orders).reply()).isEqualTo(Channel.Reply.ORDERS);
    }

    @Test
    void menuLaunchesMiniAppAndStartDismissesLegacyKeyboard() {
        var channel = new TelegramChannel(
                "123:test",
                "wh_secret",
                "test_bot",
                "http://127.0.0.1:" + server.getAddress().getPort(),
                "https://example.org",
                "https://example.org/help",
                json,
                http);
        channel.configureMenu();
        var button = json.readTree(menuRequest).path("menu_button");
        assertThat(button.path("type").asString()).isEqualTo("web_app");
        assertThat(button.path("text").asString()).isEqualTo("Открыть приложение");
        assertThat(button.at("/web_app/url").asString()).isEqualTo("https://example.org");
        menuRequest = null;
        channel.configureMenu();
        assertThat(menuRequest).isNull();
        channel.send("42", new Channel.Message("welcome", null, Channel.Reply.START));
        var welcome = json.readTree(messages.getFirst());
        assertThat(welcome.at("/reply_markup/remove_keyboard").asBoolean()).isTrue();
        assertThat(welcome.path("text").asString())
                .contains("Открыть приложение")
                .doesNotContain("Код для входа");
        channel.send("42", new Channel.Message("menu", null, Channel.Reply.MENU));
        var buttons = json.readTree(messages.getLast()).at("/reply_markup/inline_keyboard");
        assertThat(buttons.at("/0/0/web_app/url").asString()).isEqualTo("https://example.org");
        assertThat(buttons.at("/1/0/web_app/url").asString())
                .isEqualTo("https://example.org?tgWebAppStartParam=orders");
    }

    @Test
    void rejectsInvalidLaunchAndWebhook() throws Exception {
        for (String data : java.util.List.of(launch(1), launch(Instant.now().getEpochSecond()) + "0")) {
            mvc.perform(post("/integrations/v1/auth/miniapp/session")
                            .contentType("application/json")
                            .content("{\"provider\":\"TELEGRAM\",\"init_data\":\"" + data + "\"}"))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/integrations/v1/webhooks/telegram")
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isForbidden());
    }

    private void start() throws Exception {
        for (int repeat = 0; repeat < 2; repeat++) {
            mvc.perform(post("/integrations/v1/webhooks/telegram")
                            .contentType("application/json")
                            .header("X-Telegram-Bot-Api-Secret-Token", "wh_secret")
                            .content("""
                    {"update_id":1,"message":{"chat":{"type":"private","id":42},"from":{"id":42},"date":123,"text":"/start"}}
                    """))
                    .andExpect(status().isOk());
        }
        worker.deliverTelegram();
        assertThat(messages).hasSize(1);
        assertThat(json.readTree(messages.getFirst())
                        .at("/reply_markup/remove_keyboard")
                        .asBoolean())
                .isTrue();
        messages.clear();
    }

    private void subscribe() throws Exception {
        mvc.perform(put("/integrations/v1/orders/88/subscription")
                        .header("Authorization", "Bearer buyer")
                        .contentType("application/json")
                        .content("{\"enabled\":true,\"provider\":\"TELEGRAM\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));
    }

    private void event(String status) {
        feed = """
                {"events":[{"event_id":"%s","order_id":88,"status":"%s"}],"next_cursor":"%s","has_more":false}
                """.formatted(status, status, status);
        orderFeed.poll();
    }

    @Test
    void statusBeforeConsentAndRepeatedEventsProduceOneDelivery() throws Exception {
        start();
        register();
        event("READY");
        subscribe();
        subscribe();
        event("READY");
        worker.deliverTelegram();
        subscribe();
        worker.deliverTelegram();
        assertThat(messages).hasSize(1);
        assertThat(json.readTree(messages.getFirst())
                        .at("/reply_markup/inline_keyboard/0/0/web_app/url")
                        .asString())
                .isEqualTo("https://example.org?tgWebAppStartParam=order_88");
    }

    @Test
    void completionCancelsDeferredDelivery() throws Exception {
        register();
        start();
        subscribe();
        sendStatus = 429;
        event("READY");
        worker.deliverTelegram();
        assertThat(db.sql("SELECT due_at>now()+interval '40 seconds' FROM deliveries WHERE order_id=88")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        event("COMPLETED");
        db.sql("UPDATE deliveries SET due_at=now()").update();
        worker.deliverTelegram();
        assertThat(messages).hasSize(1);
    }

    @Test
    void pausePreservesPendingDeliveryAndResumesIt() throws Exception {
        register();
        start();
        subscribe();
        event("READY");
        db.sql("UPDATE delivery_control SET paused=true").update();
        worker.deliverTelegram();
        assertThat(messages).isEmpty();
        assertThat(queue.pending()).isEqualTo(1);
        assertThat(db.sql("SELECT attempts FROM deliveries WHERE order_id=88")
                        .query(Integer.class)
                        .single())
                .isZero();
        db.sql("UPDATE delivery_control SET paused=false").update();
        worker.deliverTelegram();
        assertThat(messages).hasSize(1);
    }

    @Test
    void staleDeliveryLeaseCannotFinishNewClaim() throws Exception {
        register();
        start();
        subscribe();
        event("READY");
        var first = queue.claim(Channel.Provider.TELEGRAM).orElseThrow();
        db.sql("UPDATE deliveries SET due_at=now()").update();
        var second = queue.claim(Channel.Provider.TELEGRAM).orElseThrow();
        assertThat(second.lease()).isNotEqualTo(first.lease());
        assertThat(queue.finish(first, Channel.DeliveryState.SENT, 0)).isFalse();
        assertThat(queue.finish(second, Channel.DeliveryState.SENT, 0)).isTrue();
    }

    @Test
    void olderStageCannotReplaceLaterStatus() throws Exception {
        register();
        start();
        subscribe();
        event("COOKING");
        event("ACCEPTED");
        assertThat(db.sql("SELECT status FROM order_states WHERE order_id=88")
                        .query(String.class)
                        .single())
                .isEqualTo("COOKING");
    }

    @Test
    void staleCursorReconcilesBeforeResumingDelivery() throws Exception {
        register();
        start();
        subscribe();
        event("READY");
        stale = true;
        feed = "{\"events\":[],\"next_cursor\":\"restored\",\"has_more\":false}";
        orderFeed.poll();
        worker.deliverTelegram();
        assertThat(messages).isEmpty();
        assertThat(db.sql("SELECT position FROM feed").query(String.class).single())
                .isEqualTo("restored");
        orderFeed.poll();
        worker.deliverTelegram();
        assertThat(messages).singleElement().asString().contains("Закончились ингредиенты", "order_88");
    }

    @Test
    void expiredTicketCannotBeRedeemed() throws Exception {
        String data = launch(Instant.now().getEpochSecond());
        var result = mvc.perform(post("/integrations/v1/auth/miniapp/session")
                        .contentType("application/json")
                        .content("{\"provider\":\"TELEGRAM\",\"init_data\":\"" + data + "\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        String ticket = json.readTree(result.getContentAsByteArray())
                .path("miniapp_ticket")
                .asString();
        db.sql("UPDATE tickets SET expires_at=now()").update();
        mvc.perform(post("/integrations/v1/auth/miniapp/register")
                        .contentType("application/json")
                        .content("{\"miniapp_ticket\":\"" + ticket + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void disablingMaxLeavesPendingJobsUntouchedWhileTelegramDelivers(
            @Autowired ChannelRouteService routes, @Autowired TelegramChannel telegram) throws Exception {
        maxWebhook("bot_started", 1000);
        updates.receive(new Channel.Update("telegram:1", "telegram:42", "42", 123, true, Channel.Reply.START));
        db.sql("UPDATE deliveries SET created_at=now()-interval '3 minutes' WHERE welcome_subject='max:42'")
                .update();
        var metrics = new SimpleMeterRegistry();
        try {
            var onlyTelegram =
                    new DeliveryWorker(queue, routes, new ChannelRegistry(java.util.List.of(telegram)), metrics, false);
            onlyTelegram.deliverMax();
            onlyTelegram.deliverTelegram();
            assertThat(messages).hasSize(1);
            assertThat(queue.pending()).isOne();
            assertThat(queue.queueAge(Channel.Provider.MAX)).isGreaterThanOrEqualTo(180);
            assertThat(queue.queueAge(Channel.Provider.TELEGRAM)).isZero();
            assertThat(db.sql("SELECT attempts FROM deliveries WHERE state='PENDING'")
                            .query(Integer.class)
                            .single())
                    .isZero();
            assertThat(metrics.get("bots.delivery")
                            .tags("provider", "TELEGRAM", "result", "SENT")
                            .counter()
                            .count())
                    .isOne();
            assertThat(metrics.find("bots.provider.queue.age.seconds")
                            .tag("provider", "MAX")
                            .gauge())
                    .isNull();
        } finally {
            metrics.close();
        }
        worker.deliverMax();
        assertThat(messages).hasSize(2);
        assertThat(messages.getLast()).contains("open_app");
        assertThat(queue.pending()).isZero();
    }

    @Test
    void slowMaxDoesNotHoldUpTelegramAndItsFailureIsRetried() throws Exception {
        maxWebhook("bot_started", 1000);
        maxRequest = new CompletableFuture<>();
        maxResponse = new CompletableFuture<>();
        var maxDelivery = CompletableFuture.runAsync(worker::deliverMax);
        try {
            maxRequest.get(5, TimeUnit.SECONDS);
            updates.receive(new Channel.Update("telegram:1", "telegram:42", "42", 123, true, Channel.Reply.START));
            worker.deliverTelegram();
            assertThat(messages).hasSize(2);
            assertThat(messages.getLast()).contains("remove_keyboard");
            assertThat(maxDelivery).isNotDone();
        } finally {
            maxResponse.complete(null);
            maxDelivery.get(10, TimeUnit.SECONDS);
            maxResponse = null;
        }
        assertThat(queue.pending()).isEqualTo(1);
        db.sql("UPDATE deliveries SET due_at=now() WHERE state='PENDING'").update();
        worker.deliverTelegram();
        assertThat(messages).hasSize(2);
        worker.deliverMax();
        assertThat(messages).hasSize(3);
        assertThat(messages.getLast()).contains("open_app");
        assertThat(queue.pending()).isZero();
    }

    @Test
    void rejectsExpiredOrTamperedMaxLaunchAndWrongWebhookSecret() throws Exception {
        var now = Instant.now().getEpochSecond();
        for (String data : java.util.List.of(
                launch(now - 3601, "max-test", 42), maxLaunch("menu").replace("menu", "orders"), launch(now))) {
            mvc.perform(post("/integrations/v1/auth/miniapp/session")
                            .contentType("application/json")
                            .content("{\"provider\":\"MAX\",\"init_data\":\"" + data + "\"}"))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/integrations/v1/webhooks/max")
                        .header("X-Max-Bot-Api-Secret", "untrusted")
                        .contentType("application/json")
                        .content("""
                            {"update_type":"bot_started","timestamp":1000,"chat_id":81,"user":{"user_id":42}}
                            """))
                .andExpect(status().isForbidden());
        assertThat(queue.pending()).isZero();
        assertThat(db.sql("SELECT count(*) FROM routes").query(Integer.class).single())
                .isZero();
    }

    private String registerMax() throws Exception {
        String data = maxLaunch("menu");
        mvc.perform(post("/integrations/v1/auth/miniapp/register")
                        .contentType("application/json")
                        .content(registrationRequest("MAX", data)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Set-Cookie"))
                .andExpect(jsonPath("$.access_token").value("buyer"));
        return data;
    }

    @Test
    void maxRegistrationAndReentryNeedAPrivateEventBeforeNotifications() throws Exception {
        String data = registerMax();
        mvc.perform(post("/integrations/v1/auth/miniapp/session")
                        .contentType("application/json")
                        .content("{\"provider\":\"MAX\",\"init_data\":\"" + data + "\"}"))
                .andExpect(jsonPath("$.state").value("AUTHENTICATED"))
                .andExpect(jsonPath("$.session.access_token").value("buyer"));
        String path = "/integrations/v1/orders/88/subscription";
        String subscription = "{\"enabled\":true,\"provider\":\"MAX\"}";
        mvc.perform(put(path)
                        .header("Authorization", "Bearer buyer")
                        .contentType("application/json")
                        .content(subscription))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_CHANNEL_UNAVAILABLE"));
        for (int repeat = 0; repeat < 2; repeat++) {
            mvc.perform(post("/integrations/v1/webhooks/max")
                            .header("X-Max-Bot-Api-Secret", "max_secret")
                            .contentType("application/json")
                            .content("""
                                {"update_type":"message_created","timestamp":1000,"message":{
                                "recipient":{"chat_type":"dialog","chat_id":81},"sender":{"user_id":42,"is_bot":false},
                                "body":{"mid":"mid.abc","text":"/orders"}}}
                                """))
                    .andExpect(status().isOk());
        }
        worker.deliverMax();
        assertThat(messages).singleElement().asString().contains("open_app", "orders");
        mvc.perform(put(path)
                        .header("Authorization", "Bearer buyer")
                        .contentType("application/json")
                        .content(subscription))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("MAX"));
        event("CANCELLED");
        worker.deliverTelegram();
        assertThat(messages).hasSize(1);
        worker.deliverMax();
        assertThat(messages).hasSize(2);
        assertThat(messages.getLast()).contains("отменён", "order_88");
        maxWebhook("bot_stopped", 3000);
        maxWebhook("bot_started", 2000);
        worker.deliverMax();
        assertThat(messages).hasSize(2);
        mvc.perform(get("/integrations/v1/me/bot-channels").header("Authorization", "Bearer buyer"))
                .andExpect(jsonPath("$.channels[1].linked").value(true))
                .andExpect(jsonPath("$.channels[1].can_notify").value(false));
    }

    @Test
    void linksExistingBuyerToMaxWithTicket() throws Exception {
        String data = launch(Instant.now().getEpochSecond(), "max-test", 42);
        mvc.perform(post("/integrations/v1/auth/miniapp/link")
                        .header("Authorization", "Bearer buyer")
                        .contentType("application/json")
                        .content(registrationRequest("MAX", data)))
                .andExpect(status().isNoContent());
        mvc.perform(get("/integrations/v1/me/bot-channels").header("Authorization", "Bearer buyer"))
                .andExpect(jsonPath("$.channels[1].provider").value("MAX"))
                .andExpect(jsonPath("$.channels[1].linked").value(true))
                .andExpect(jsonPath("$.channels[1].can_notify").value(false));
    }

    @Test
    void pairsTelegramFromMaxAndKeepsTheSameBuyer() throws Exception {
        registerMax();
        String path = "/integrations/v1/auth/miniapp/pairings";
        var created = mvc.perform(post(path)
                        .header("Authorization", "Bearer buyer")
                        .contentType("application/json")
                        .content("{\"provider\":\"TELEGRAM\"}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse();
        var pairing = json.readTree(created.getContentAsByteArray());
        String url = pairing.path("launch_url").asString();
        assertThat(url).startsWith("https://t.me/test_bot?startapp=link_");
        String code = url.substring(url.indexOf("link_") + 5);
        String data = launch(Instant.now().getEpochSecond());
        var claimed = mvc.perform(post(path + "/claim")
                        .contentType("application/json")
                        .content("{\"pairing_code\":\"" + code + "\",\"init_data\":\"" + data + "\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        String comparison = json.readTree(claimed.getContentAsByteArray())
                .path("comparison_code")
                .asString();
        mvc.perform(post(path + "/" + pairing.path("pairing_id").asString() + "/confirm")
                        .header("Authorization", "Bearer buyer")
                        .contentType("application/json")
                        .content("{\"comparison_code\":\"" + comparison + "\"}"))
                .andExpect(jsonPath("$.state").value("CONFIRMED"));
        mvc.perform(post("/integrations/v1/auth/miniapp/session")
                        .contentType("application/json")
                        .content("{\"provider\":\"TELEGRAM\",\"init_data\":\"" + data + "\"}"))
                .andExpect(jsonPath("$.session.access_token").value("buyer"));
        assertThat(db.sql("SELECT subject FROM routes WHERE user_id=7")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("telegram:42", "max:42");
    }

    @Test
    void pairsMaxWithTelegramAndRoutesOnlyToTheSelectedPrivateChat() throws Exception {
        register();
        start();
        String path = "/integrations/v1/auth/miniapp/pairings";
        var response = mvc.perform(post(path)
                        .header("Authorization", "Bearer buyer")
                        .contentType("application/json")
                        .content("{\"provider\":\"MAX\"}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse();
        var pairing = json.readTree(response.getContentAsByteArray());
        String url = pairing.path("launch_url").asString();
        assertThat(url).startsWith("https://max.ru/test_max_bot?startapp=link_");
        String code = url.substring(url.indexOf("link_") + 5);
        String id = pairing.path("pairing_id").asString();
        long now = Instant.now().getEpochSecond();
        String data = maxLaunch("link_" + code);
        String claim = "{\"pairing_code\":\"" + code + "\",\"init_data\":\"%s\"}";
        mvc.perform(post(path + "/claim").contentType("application/json").content(claim.formatted(launch(now))))
                .andExpect(status().isUnauthorized());
        var claimed = mvc.perform(
                        post(path + "/claim").contentType("application/json").content(claim.formatted(data)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        String comparison = json.readTree(claimed.getContentAsByteArray())
                .path("comparison_code")
                .asString();
        assertThat(comparison).matches("[0-9]{6}");
        mvc.perform(post(path + "/claim").contentType("application/json").content(claim.formatted(data)))
                .andExpect(jsonPath("$.comparison_code").value(comparison));
        mvc.perform(post(path + "/claim")
                        .contentType("application/json")
                        .content(claim.formatted(launch(now, "max-test", 43))))
                .andExpect(status().isConflict());
        mvc.perform(get(path + "/" + id).header("Authorization", "Bearer buyer"))
                .andExpect(jsonPath("$.comparison_code").value(comparison));
        loseLinkResponse = true;
        mvc.perform(post(path + "/" + id + "/confirm")
                        .header("Authorization", "Bearer buyer")
                        .contentType("application/json")
                        .content("{\"comparison_code\":\"" + comparison + "\"}"))
                .andExpect(status().isServiceUnavailable());
        db.sql("UPDATE pairings SET expires_at=now()").update();
        for (int repeat = 0; repeat < 2; repeat++) {
            mvc.perform(post(path + "/" + id + "/confirm")
                            .header("Authorization", "Bearer buyer")
                            .contentType("application/json")
                            .content("{\"comparison_code\":\"" + comparison + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.state").value("CONFIRMED"));
        }
        mvc.perform(post("/integrations/v1/auth/miniapp/session")
                        .contentType("application/json")
                        .content("{\"provider\":\"MAX\",\"init_data\":\"" + data + "\"}"))
                .andExpect(jsonPath("$.session.access_token").value("buyer"));
        assertThat(db.sql("SELECT subject FROM routes WHERE user_id=7")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("telegram:42", "max:42");
        for (int repeat = 0; repeat < 2; repeat++) maxWebhook("bot_started", 1000);
        worker.deliverMax();
        assertThat(messages).singleElement().asString().contains("open_app", "orders", "test_max_bot");
        subscribe();
        event("READY");
        mvc.perform(put("/integrations/v1/orders/88/subscription")
                        .header("Authorization", "Bearer buyer")
                        .contentType("application/json")
                        .content("{\"enabled\":true,\"provider\":\"MAX\"}"))
                .andExpect(status().isOk());
        worker.deliverMax();
        assertThat(messages).hasSize(2);
        assertThat(messages.getLast()).contains("open_app", "order_88");
        maxWebhook("bot_stopped", 2000);
        mvc.perform(get("/integrations/v1/me/bot-channels").header("Authorization", "Bearer buyer"))
                .andExpect(jsonPath("$.channels[0].can_notify").value(true))
                .andExpect(jsonPath("$.channels[1].can_notify").value(false));
    }

    private void maxWebhook(String type, long time) throws Exception {
        mvc.perform(post("/integrations/v1/webhooks/max")
                        .header("X-Max-Bot-Api-Secret", "max_secret")
                        .contentType("application/json")
                        .content("""
                            {"update_type":"%s","timestamp":%d,"chat_id":81,"user":{"user_id":42}}
                            """.formatted(type, time)))
                .andExpect(status().isOk());
    }
}
