package shawarma.support;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

/** Управляемые часы для тестов: время меняется вручную и одинаково видно всем потокам. */
public final class MutableClock extends Clock {

    private final AtomicReference<Instant> time;
    private final ZoneId zone;

    public MutableClock(Instant initial) {
        this(new AtomicReference<>(initial), ZoneOffset.UTC);
    }

    private MutableClock(AtomicReference<Instant> time, ZoneId zone) {
        this.time = time;
        this.zone = zone;
    }

    public void set(Instant now) {
        time.set(now);
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new MutableClock(time, zone);
    }

    @Override
    public Instant instant() {
        return time.get();
    }
}
