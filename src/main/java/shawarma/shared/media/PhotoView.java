package shawarma.shared.media;

import java.util.UUID;

public record PhotoView(String url, int width, int height) {

    public static final String PATH = "/api/v1/media";

    public static PhotoView from(UUID id, int width, int height) {
        return id == null ? null : new PhotoView(PATH + "/" + id, width, height);
    }
}
