package shawarma.integration;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static shawarma.support.PlaceScheduleExamples.at;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import shawarma.support.MutableClock;
import shawarma.support.PostgresTestConfiguration;

@SpringBootTest(properties = {"business.place.status-update.enabled=true", "business.place.status-update.delay=PT0.1S"})
@ActiveProfiles({"persistence-test", "security-test"})
@Import({PostgresTestConfiguration.class, PlaceStatusSchedulerIntegrationTest.TimeConfig.class})
class PlaceStatusSchedulerIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MutableClock clock;

    @Test
    void startupAndPeriodicUpdatesWorkWithoutHttpRequests() throws Exception {
        // Dev-данные содержат OPEN, но при старте сейчас полночь по времени Уфы.
        assertThat(jdbc.queryForList("SELECT status FROM places", String.class)).containsOnly("CLOSED");
        long placeId = requireNonNull(
                jdbc.queryForObject("SELECT place_id FROM employees WHERE username = 'dev_vuz_manager'", Long.class));
        jdbc.update("UPDATE places SET opening_time = '10:00', closing_time = '22:00' WHERE id = ?", placeId);
        clock.set(at("10:00:00"));
        awaitStatus(placeId, "OPEN");
        setPause(placeId, at("10:01:00"));
        clock.set(at("10:01:00"));
        awaitStatus(placeId, "OPEN");
        setPause(placeId, null);
        clock.set(at("21:45:00.000001"));
        awaitStatus(placeId, "CLOSING_SOON");
        assertThat(jdbc.queryForObject(
                        "SELECT paused_until IS NULL AND pause_started_at IS NULL FROM places WHERE id = ?",
                        Boolean.class,
                        placeId))
                .isTrue();
        clock.set(at("22:00:00"));
        awaitStatus(placeId, "CLOSED");
        clock.set(at("10:00:00").plusSeconds(86400));
        awaitStatus(placeId, "OPEN");
    }

    private void setPause(long placeId, Instant until) {
        jdbc.update(
                "UPDATE places SET status = 'PAUSED', pause_started_at = ?, paused_until = ? WHERE id = ?",
                Timestamp.from(clock.instant()),
                until == null ? null : Timestamp.from(until),
                placeId);
    }

    private void awaitStatus(long placeId, String expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (expected.equals(jdbc.queryForObject("SELECT status FROM places WHERE id = ?", String.class, placeId))) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Планировщик не установил " + expected);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TimeConfig {
        @Bean
        MutableClock mutableClock() {
            return new MutableClock(at("00:00:00"));
        }

        @Bean
        @Primary
        Clock testClock(MutableClock mutableClock) {
            return Clock.tick(mutableClock, Duration.ofNanos(1_000));
        }
    }
}
