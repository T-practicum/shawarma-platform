package shawarma.common.security.session;

import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "security.refresh.cleanup.enabled", matchIfMissing = true)
@RequiredArgsConstructor
class RefreshSessionCleanup {

    private final RefreshSessionRepository sessions;
    private final Clock clock;

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT5M")
    public void cleanup() {
        sessions.deleteExpired(clock.instant());
    }
}
