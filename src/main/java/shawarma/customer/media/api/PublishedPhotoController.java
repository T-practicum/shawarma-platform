package shawarma.customer.media.api;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.ServletWebRequest;
import shawarma.customer.media.application.PublishedPhotoService;
import shawarma.shared.media.PhotoView;

@RestController
@RequiredArgsConstructor
public class PublishedPhotoController {

    private static final String CACHE_CONTROL = "public, max-age=300";

    private final PublishedPhotoService photos;

    @GetMapping(PhotoView.PATH + "/{id}")
    public void get(@PathVariable UUID id, ServletWebRequest request, HttpServletResponse response) throws IOException {
        var photo = photos.requirePublished(id);
        String etag = '"' + id.toString() + '"';
        boolean preconditionsHandled = request.checkNotModified(etag);
        if (response.getStatus() == HttpServletResponse.SC_NOT_MODIFIED) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL);
            return;
        }
        // Spring выставляет ETag ещё до открытия файла.
        response.setHeader(HttpHeaders.ETAG, null);
        if (preconditionsHandled) {
            return;
        }
        try (var content = photos.open(photo)) {
            response.setHeader(HttpHeaders.ETAG, etag);
            response.setHeader(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL);
            response.setContentType(photo.contentType());
            response.setContentLengthLong(photo.sizeBytes());
            content.transferTo(response.getOutputStream());
        }
    }
}
