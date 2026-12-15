package bots.channels.max;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import bots.channels.Channel;
import bots.channels.Channel.DeliveryState;
import bots.channels.Channel.Message;
import bots.channels.Channel.Reply;
import bots.channels.Channel.Result;
import bots.web.Failure;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class MaxChannelTest {
    private static final String SECRET = "test_secret";
    private static final String ENDPOINT = "https://max.example.org/messages?user_id=42";
    private static final Message START = new Message("Привет!", null, Reply.START);
    private final JsonMapper json = JsonMapper.builder().build();
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();
    private final MaxChannel channel = new MaxChannel(
            "token", SECRET, "test_bot", "https://max.example.org", "https://example.org/help", json, builder, metrics);

    private JsonNode message(String text, String chatType, boolean bot) {
        return json.readTree("""
                {"update_type":"message_created","timestamp":12345,"message":{
                    "recipient":{"chat_type":"%s","chat_id":81},
                    "sender":{"user_id":42,"is_bot":%s},
                    "body":{"mid":"mid.abc","text":"%s"}}}
                """.formatted(chatType, bot, text));
    }

    @ParameterizedTest
    @CsvSource({
        "/start,START",
        "/start data,START",
        "Старт,START",
        "/menu,MENU",
        "Меню,MENU",
        "Заказать,MENU",
        "/orders,ORDERS",
        "Заказы,ORDERS",
        "'  МОИ ЗАКАЗЫ  ',ORDERS",
        "/help,HELP",
        "Помощь,HELP",
        "/startled,",
        "обычное сообщение,"
    })
    void observesPrivateMessagesAndRepliesOnlyToCommands(String text, Reply reply) {
        var update = channel.parse(SECRET, message(text, "dialog", false));
        assertThat(update).isEqualTo(new Channel.Update("max:mid.abc", "max:42", "42", 12345, true, reply));
    }

    @Test
    void rejectsWrongSecretAndIgnoresPublicChatsAndBots() {
        var dialog = message("/start", "dialog", false);
        assertThatThrownBy(() -> channel.parse("wrong", dialog))
                .isInstanceOfSatisfying(
                        Failure.class, failure -> assertThat(failure.status).isEqualTo(403));
        assertThat(channel.parse(SECRET, message("/menu", "chat", false))).isNull();
        assertThat(channel.parse(SECRET, message("/orders", "channel", false))).isNull();
        assertThat(channel.parse(SECRET, message("/help", "dialog", true))).isNull();
    }

    @ParameterizedTest
    @CsvSource({"MENU,menu", "ORDERS,orders"})
    void postsOneButtonForTheRequestedScreen(Reply reply, String payload) {
        server.expect(requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "token"))
                .andExpect(jsonPath("$.attachments[0].type").value("inline_keyboard"))
                .andExpect(jsonPath("$.attachments[0].payload.buttons.length()").value(1))
                .andExpect(
                        jsonPath("$.attachments[0].payload.buttons[0][0].type").value("open_app"))
                .andExpect(jsonPath("$.attachments[0].payload.buttons[0][0].web_app")
                        .value("test_bot"))
                .andExpect(jsonPath("$.attachments[0].payload.buttons[0][0].payload")
                        .value(payload))
                .andRespond(withSuccess("{\"message\":{}}", MediaType.APPLICATION_JSON));
        assertThat(channel.send("42", new Message("Привет!", null, reply)).state())
                .isEqualTo(DeliveryState.SENT);
        server.verify();
    }

    @Test
    void helpIncludesInstructionsAndSupportLink() {
        server.expect(requestTo(ENDPOINT))
                .andExpect(
                        jsonPath("$.attachments[0].payload.buttons[1][1].type").value("link"))
                .andExpect(
                        jsonPath("$.attachments[0].payload.buttons[1][1].url").value("https://example.org/help"))
                .andExpect(jsonPath("$.text").value(org.hamcrest.Matchers.containsString("/orders")))
                .andRespond(withSuccess("{\"message\":{}}", MediaType.APPLICATION_JSON));
        channel.send("42", new Message("Привет!", null, Reply.HELP));
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "chat.denied", "{\"code\":\"other\",\"message\":\"chat.denied\"}"})
    void malformedOrUnrelatedForbiddenResponseDoesNotBlockUser(String body) {
        server.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).body(body));
        assertThat(channel.send("42", START).state()).isEqualTo(DeliveryState.FAILED);
    }

    @Test
    void classifiesErrorsAndCountsOnlyAuthenticationFailures() {
        server.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).body("{\"code\":\"chat.denied\"}"));
        server.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.BAD_REQUEST));
        server.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        server.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "45"));
        server.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThat(channel.send("42", START).state()).isEqualTo(DeliveryState.BLOCKED);
        assertThat(channel.send("42", START).state()).isEqualTo(DeliveryState.FAILED);
        var timestamp =
                metrics.get("bots.max.last.auth.error.timestamp.seconds").gauge();
        assertThat(timestamp.value()).isZero();
        long before = Instant.now().getEpochSecond();
        assertThat(channel.send("42", START).state()).isEqualTo(DeliveryState.FAILED);
        double lastError = timestamp.value();
        assertThat(lastError).isBetween((double) before, (double) Instant.now().getEpochSecond());
        assertThat(channel.send("42", START)).isEqualTo(Result.retry(45));
        assertThat(channel.send("42", START)).isEqualTo(Result.retry(0));
        assertThat(timestamp.value()).isEqualTo(lastError);
        assertThat(metrics.get("bots.max.auth.errors").counter().count()).isEqualTo(1);
        server.verify();
    }
}
