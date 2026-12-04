package shawarma.business.review.application;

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
import shawarma.common.pagination.TimeIdCursor;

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

        var before = TimeIdCursor.parse(cursor, "Некорректный курсор отзывов");
        var rows = reviews.findPage(placeId, before.createdAt(), before.id(), limit + 1);
        if (rows.size() <= limit) {
            return new Page(rows, null);
        }
        var last = rows.get(limit - 1);
        return new Page(rows.subList(0, limit), last.createdAt() + "/" + last.id());
    }

    public record Page(List<PlaceReview> items, String nextCursor) {

        public Page {
            items = List.copyOf(items);
        }
    }
}
