package shawarma.business.media.application;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "media.cleanup.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class PhotoCleanupScheduler {

    private final PhotoCleanupService cleanupService;

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT5M")
    public void cleanup() {
        cleanupService.cleanBatch();
    }
}
