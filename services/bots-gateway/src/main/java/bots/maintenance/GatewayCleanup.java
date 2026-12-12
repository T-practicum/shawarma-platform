package bots.maintenance;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
record GatewayCleanup(CleanupRepository repository) {
    @Scheduled(fixedDelay = 3600000, initialDelay = 3600000)
    void cleanup() {
        repository.deleteExpiredRecords();
    }
}
