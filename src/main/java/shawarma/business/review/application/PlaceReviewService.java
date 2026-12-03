package shawarma.business.review.application;

import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.review.domain.PlaceReview;
import shawarma.business.review.persistence.PlaceReviewRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

@Service
@RequiredArgsConstructor
public class PlaceReviewService {

    private final PlaceAccessGuard access;
    private final PlaceReviewRepository reviews;

    @PreAuthorize("hasRole('MANAGER')")
    @Transactional(readOnly = true)
    public Page list(long placeId, int limit, String cursor) {
        access.checkAccess(placeId);
        if (limit < 1 || limit > 100) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "limit должен быть от 1 до 100");
        }

        var before = cursor == null ? new ReviewCursor(null, 0) : ReviewCursor.parse(cursor);
        var rows = reviews.findPage(placeId, before.createdAt(), before.id(), limit + 1);
        if (rows.size() <= limit) {
            return new Page(rows, null);
        }
        var last = rows.get(limit - 1);
        return new Page(rows.subList(0, limit), last.createdAt() + "/" + last.id());
    }

    public record Page(List<PlaceReview> items, String nextCursor) {}

    private record ReviewCursor(OffsetDateTime createdAt, long id) {
        static ReviewCursor parse(String cursor) {
            String[] parts = cursor.split("/", 2);
            try {
                if (parts.length == 2) {
                    var time = OffsetDateTime.parse(parts[0]);
                    long id = Long.parseLong(parts[1]);
                    if (id > 0 && time.getYear() >= 1 && time.getYear() <= 9999) {
                        return new ReviewCursor(time, id);
                    }
                }
            } catch (DateTimeException | NumberFormatException ignored) {
                // Некорректная дата и номер отзыва возвращают одну ошибку.
            }
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректный курсор отзывов");
        }
    }
}
