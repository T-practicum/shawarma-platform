package shawarma.business.media.api.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import shawarma.business.media.application.PhotoManagementService.UploadedPhoto;

public record UploadedPhotoResponse(@JsonProperty("photo_id") UUID photoId,
                                    @JsonProperty("content_type") String contentType,
                                    @JsonProperty("size_bytes") long sizeBytes,
                                    int width, int height) {

    public static UploadedPhotoResponse from(UploadedPhoto photo) {
        return new UploadedPhotoResponse(photo.id(), photo.contentType(), photo.sizeBytes(), photo.width(), photo.height());
    }
}
