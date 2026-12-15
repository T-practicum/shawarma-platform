package bots.channels.max;

import static org.assertj.core.api.Assertions.assertThat;

import bots.channels.Channel;
import bots.channels.ChannelRegistry;
import bots.channels.telegram.TelegramChannel;
import bots.channels.telegram.TelegramPolling;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class ChannelConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(
                    ChannelRegistry.class, TelegramChannel.class, TelegramPolling.class, MaxChannel.class)
            .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
            .withBean(RestClient.Builder.class, RestClient::builder)
            .withBean(SimpleMeterRegistry.class)
            .withPropertyValues("app.support=https://example.org/help");

    @Test
    void maxAloneNeedsNoTelegramCredentialsOrPolling() {
        context.withPropertyValues(
                        "telegram.enabled=false",
                        "telegram.polling=true",
                        "max.enabled=true",
                        "max.token=test",
                        "max.secret=secret",
                        "max.name=test_bot",
                        "max.url=https://example.org")
                .run(app -> {
                    assertThat(app).hasNotFailed().doesNotHaveBean(TelegramPolling.class);
                    assertThat(app.getBean(ChannelRegistry.class).enabled())
                            .extracting(Channel::provider)
                            .containsExactly(Channel.Provider.MAX);
                });
    }

    @Test
    void telegramAloneNeedsNoMaxCredentials() {
        context.withPropertyValues(
                        "max.enabled=false",
                        "app.url=https://example.org",
                        "telegram.enabled=true",
                        "telegram.token=test",
                        "telegram.secret=secret",
                        "telegram.name=test_bot",
                        "telegram.url=https://example.org")
                .run(app -> {
                    assertThat(app).hasNotFailed().doesNotHaveBean(MaxChannel.class);
                    assertThat(app.getBean(ChannelRegistry.class).enabled())
                            .extracting(Channel::provider)
                            .containsExactly(Channel.Provider.TELEGRAM);
                });
    }
}
