package shawarma.business.media.api;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import shawarma.business.media.api.dto.UploadedPhotoResponse;
import shawarma.business.media.application.PhotoManagementService;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/business/places/{placeId}")
public class PhotoManagementController {

    private final PhotoManagementService photos;

    @PutMapping(path = "/photo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UploadedPhotoResponse uploadPlacePhoto(@PathVariable long placeId,
                                                  @RequestPart("file") List<MultipartFile> files) {
        return UploadedPhotoResponse.from(photos.upload(placeId, null, singleFile(files)));
    }

    @PutMapping(path = "/menu/{itemId}/photo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UploadedPhotoResponse uploadMenuItemPhoto(@PathVariable long placeId, @PathVariable long itemId,
                                                     @RequestPart("file") List<MultipartFile> files) {
        return UploadedPhotoResponse.from(photos.upload(placeId, itemId, singleFile(files)));
    }

    @DeleteMapping("/photo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removePlacePhoto(@PathVariable long placeId) {
        photos.remove(placeId, null);
    }

    @DeleteMapping("/menu/{itemId}/photo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMenuItemPhoto(@PathVariable long placeId, @PathVariable long itemId) {
        photos.remove(placeId, itemId);
    }

    private static MultipartFile singleFile(List<MultipartFile> files) {
        if (files.size() != 1) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Загрузите одно фото");
        }
        return files.getFirst();
    }
}
