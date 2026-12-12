package bots;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@Service
class Routes {
    private final JdbcClient db;
    private final Channels channels;

    Routes(JdbcClient db, Channels channels) {
        this.db = db;
        this.channels = channels;
    }

    @Transactional
    public void link(String subject, long user) {
        String prefix = Channel.Provider.fromSubject(subject).prefix();
        db.sql("UPDATE routes SET user_id=NULL WHERE user_id=? AND subject<>? AND starts_with(subject,?)")
                .params(user, subject, prefix)
                .update();
        db.sql("""
                INSERT INTO routes(subject,user_id) VALUES (?,?)
                ON CONFLICT(subject) DO UPDATE SET user_id=excluded.user_id
                """).params(subject, user).update();
    }

    void observe(String subject, String chat, long timestamp, boolean available) {
        db.sql("""
                INSERT INTO routes(subject,chat_id,observed_at,available) VALUES (?,?,?,?)
                ON CONFLICT(subject) DO UPDATE SET chat_id=excluded.chat_id,
                    observed_at=excluded.observed_at, available=excluded.available
                WHERE routes.observed_at < excluded.observed_at OR
                     (routes.observed_at = excluded.observed_at AND NOT excluded.available)
                """).params(subject, chat, timestamp, available).update();
    }

    void markBlocked(String subject, String chat, long observedAt) {
        db.sql("UPDATE routes SET available=false WHERE subject=? AND chat_id=? AND observed_at=?")
                .params(subject, chat, observedAt)
                .update();
    }

    @Transactional
    public void receive(Channel.Update update) {
        if (update == null
                || db.sql("INSERT INTO inbox(event_key) VALUES (?) ON CONFLICT DO NOTHING")
                                .param(update.key())
                                .update()
                        == 0) return;
        observe(update.subject(), update.chat(), update.timestamp(), update.available());
        if (update.reply() != null) {
            String job = "welcome:" + update.key();
            db.sql("INSERT INTO deliveries(job_key,welcome_subject,reply_kind) VALUES (?,?,?) ON CONFLICT DO NOTHING")
                    .params(job, update.subject(), update.reply().name())
                    .update();
        }
    }

    String recipient(long user, Channel.Provider provider) {
        channels.require(provider);
        return db.sql("SELECT subject FROM routes WHERE user_id=? AND subject LIKE ? AND available")
                .params(user, provider.prefix() + "%")
                .query(String.class)
                .optional()
                .orElseThrow(() -> new Failure(409, "NOTIFICATION_CHANNEL_UNAVAILABLE"));
    }

    record Info(Channel.Provider provider, boolean enabled, boolean linked, boolean canNotify) {}

    List<Info> list(long user) {
        return Arrays.stream(Channel.Provider.values())
                .map(provider -> {
                    boolean enabled = channels.enabled().stream().anyMatch(channel -> channel.provider() == provider);
                    var available = db.sql("SELECT available FROM routes WHERE user_id=? AND subject LIKE ?")
                            .params(user, provider.prefix() + "%")
                            .query(Boolean.class)
                            .optional();
                    return new Info(provider, enabled, available.isPresent(), enabled && available.orElse(false));
                })
                .toList();
    }
}

@RestController
record ChannelController(Routes routes, Channels channels, Platform platform) {
    @GetMapping("/integrations/v1/me/bot-channels")
    Map<String, List<Routes.Info>> list(@RequestHeader(value = "Authorization", required = false) String bearer) {
        return Map.of("channels", routes.list(platform.me(bearer)));
    }

    @PostMapping("/integrations/v1/webhooks/telegram")
    void telegram(
            @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secret,
            @RequestBody JsonNode body) {
        routes.receive(channels.require(Channel.Provider.TELEGRAM).parse(secret, body));
    }

    @PostMapping("/integrations/v1/webhooks/max")
    void max(
            @RequestHeader(value = "X-Max-Bot-Api-Secret", required = false) String secret,
            @RequestBody JsonNode body) {
        routes.receive(channels.require(Channel.Provider.MAX).parse(secret, body));
    }
}
