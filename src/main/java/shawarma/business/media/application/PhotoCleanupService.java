package shawarma.business.media.application;

import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.media.persistence.PhotoRepository;
import shawarma.common.error.ApiException;
import shawarma.common.storage.PhotoObjectStorage;

@Service
@RequiredArgsConstructor
@Slf4j
public class PhotoCleanupService {

    private static final Duration PENDING_TTL = Duration.ofHours(1);
    private static final Duration DELETE_GRACE = Duration.ofMinutes(5);
    private static final int BATCH_SIZE = 50;

    private final PhotoRepository photos;
    private final PhotoObjectStorage storage;
    private final Clock clock;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void cleanBatch() {
        if (!storage.isConfigured()) {
            return;
        }
        var now = clock.instant();
        photos.expirePending(now.minus(PENDING_TTL), now, BATCH_SIZE);
        for (var candidate : photos.findDeletions(now.minus(DELETE_GRACE), BATCH_SIZE)) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            try {
                storage.delete(candidate.objectKey());
            } catch (ApiException exception) {
                photos.deferDeletion(candidate.id(), clock.instant());
                log.atWarn().addArgument(candidate::id).log("Удаление фото {} отложено");
                continue;
            }
            photos.removeDeleted(candidate.id());
        }
    }
}
