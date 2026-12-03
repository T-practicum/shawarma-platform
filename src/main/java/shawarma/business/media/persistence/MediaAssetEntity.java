package shawarma.business.media.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import shawarma.shared.media.PhotoView;

@Entity
@Table(name = "media_assets")
@Immutable
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MediaAssetEntity {

    @Id
    private UUID id;

    private int width;
    private int height;

    @Column(nullable = false, length = 20)
    private String status;

    public PhotoView publishedPhoto() {
        return "READY".equals(status) ? PhotoView.from(id, width, height) : null;
    }
}
