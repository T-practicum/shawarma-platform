package bots.channels.persistence;

import bots.channels.Channel;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ChannelRouteRepository {
    private final JdbcClient db;

    public ChannelRouteRepository(JdbcClient db) {
        this.db = db;
    }

    public void link(String subject, long user, String prefix) {
        db.sql("UPDATE routes SET user_id=NULL WHERE user_id=? AND subject<>? AND starts_with(subject,?)")
                .params(user, subject, prefix)
                .update();
        db.sql("""
                INSERT INTO routes(subject,user_id) VALUES (?,?)
                ON CONFLICT(subject) DO UPDATE SET user_id=excluded.user_id
                """).params(subject, user).update();
    }

    public void observe(String subject, String chat, long timestamp, boolean available) {
        db.sql("""
                INSERT INTO routes(subject,chat_id,observed_at,available) VALUES (?,?,?,?)
                ON CONFLICT(subject) DO UPDATE SET chat_id=excluded.chat_id,
                    observed_at=excluded.observed_at, available=excluded.available
                WHERE routes.observed_at < excluded.observed_at OR
                     (routes.observed_at = excluded.observed_at AND NOT excluded.available)
                """).params(subject, chat, timestamp, available).update();
    }

    public void markBlocked(String subject, String chat, long observedAt) {
        db.sql("UPDATE routes SET available=false WHERE subject=? AND chat_id=? AND observed_at=?")
                .params(subject, chat, observedAt)
                .update();
    }

    public Optional<String> recipient(long user, Channel.Provider provider) {
        return db.sql("SELECT subject FROM routes WHERE user_id=? AND subject LIKE ? AND available")
                .params(user, provider.prefix() + "%")
                .query(String.class)
                .optional();
    }

    public Optional<Boolean> availability(long user, Channel.Provider provider) {
        return db.sql("SELECT available FROM routes WHERE user_id=? AND subject LIKE ?")
                .params(user, provider.prefix() + "%")
                .query(Boolean.class)
                .optional();
    }
}
