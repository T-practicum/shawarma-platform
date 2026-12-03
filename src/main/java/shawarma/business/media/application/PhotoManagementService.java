package shawarma.business.media.application;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamSource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import shawarma.business.auth.application.ActiveManagerAccess;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.media.image.PhotoProcessor;
import shawarma.business.media.image.PhotoProcessor.NormalizedPhoto;
import shawarma.business.media.persistence.PhotoRepository;
import shawarma.business.menu.persistence.MenuItemRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.storage.PhotoObjectStorage;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('MANAGER')")
public class PhotoManagementService {

    private final PlaceAccessGuard access;
    private final ActiveManagerAccess managers;
    private final MenuItemRepository menu;
    private final PhotoRepository photos;
    private final PhotoProcessor processor;
    private final PhotoObjectStorage storage;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public UploadedPhoto upload(long placeId, Long itemId, InputStreamSource file) {
        long employeeId = managers.check(placeId);
        if (!photos.targetExists(placeId, itemId)) {
            throw targetNotFound(itemId);
        }

        storage.requireConfigured();
        var photo = normalize(file);
        byte[] bytes = photo.bytes();
        var photoId = UUID.randomUUID();
        String objectKey = "photos/" + photoId;
        transactions.executeWithoutResult(status -> photos.reserve(
                photoId,
                placeId,
                itemId,
                employeeId,
                objectKey,
                photo.contentType(),
                bytes.length,
                photo.width(),
                photo.height(),
                clock.instant()));
        storage.put(objectKey, bytes, photo.contentType());

        transactions.executeWithoutResult(status -> publish(placeId, itemId, photoId));
        return new UploadedPhoto(photoId, photo.contentType(), bytes.length, photo.width(), photo.height());
    }

    @Transactional
    public void remove(long placeId, Long itemId) {
        managers.lock(placeId);
        var target = photos.lockTarget(placeId, itemId).orElseThrow(() -> targetNotFound(itemId));
        if (target.photoId() != null) {
            photos.setTargetPhoto(placeId, itemId, null);
            retire(target.photoId(), clock.instant());
        }
    }

    private void publish(long placeId, Long itemId, UUID photoId) {
        managers.lock(placeId);
        var target = photos.lockTarget(placeId, itemId).orElseThrow(() -> targetNotFound(itemId));
        Instant now = clock.instant();
        if (!photos.markReady(photoId, placeId, itemId, now)) {
            throw new ApiException(ErrorCode.PHOTO_UPLOAD_EXPIRED, "Срок загрузки фото истёк. Загрузите его снова.");
        }
        photos.setTargetPhoto(placeId, itemId, photoId);
        if (target.photoId() != null) {
            retire(target.photoId(), now);
        }
    }

    private void retire(UUID photoId, Instant now) {
        if (!photos.markForDeletion(photoId, now)) {
            throw new IllegalStateException("Не удалось снять привязанное фото: " + photoId);
        }
    }

    private ApiException targetNotFound(Long itemId) {
        if (itemId != null) {
            menu.findPlaceId(itemId).ifPresent(access::checkAccess);
        }
        return new ApiException(ErrorCode.RESOURCE_NOT_FOUND, itemId == null ? "Точка не найдена" : "Блюдо не найдено");
    }

    private NormalizedPhoto normalize(InputStreamSource file) {
        try (var input = file.getInputStream()) {
            return processor.process(input);
        } catch (IOException exception) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Не удалось прочитать фото", exception);
        }
    }

    public record UploadedPhoto(UUID id, String contentType, long sizeBytes, int width, int height) {}
}
