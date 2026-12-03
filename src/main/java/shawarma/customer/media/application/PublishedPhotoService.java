package shawarma.customer.media.application;

import java.io.InputStream;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.storage.PhotoObjectStorage;
import shawarma.customer.media.persistence.PublishedPhotoRepository;
import shawarma.customer.media.persistence.PublishedPhotoRepository.PublishedPhoto;

@Service
@RequiredArgsConstructor
public class PublishedPhotoService {

    private final PublishedPhotoRepository photos;
    private final PhotoObjectStorage storage;

    public PublishedPhoto requirePublished(UUID id) {
        return photos.find(id)
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Фото не найдено"));
    }

    public InputStream open(PublishedPhoto photo) {
        return storage.open(photo.objectKey());
    }
}
