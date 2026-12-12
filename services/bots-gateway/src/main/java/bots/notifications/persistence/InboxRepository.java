package bots.notifications.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InboxRepository {
    private final JdbcClient db;

    public InboxRepository(JdbcClient db) {
        this.db = db;
    }

    public boolean recordIfNew(String key) {
        return db.sql("INSERT INTO inbox(event_key) VALUES (?) ON CONFLICT DO NOTHING")
                        .param(key)
                        .update()
                == 1;
    }
}
