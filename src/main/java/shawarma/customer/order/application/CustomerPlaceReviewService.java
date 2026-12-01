package shawarma.customer.order.application;

import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.customer.catalog.application.CatalogService;
import shawarma.customer.order.domain.OrderReview;
import shawarma.customer.order.persistence.OrderReviewRepository;
import shawarma.customer.order.persistence.OrderReviewRepository.PlaceReviewRow;

@Service
@RequiredArgsConstructor
public class CustomerPlaceReviewService {

    private final CatalogService catalog;
    private final OrderReviewRepository reviews;

    @PreAuthorize("hasAuthority('ROLE_CUSTOMER')")
    @Transactional(readOnly = true)
    public Page list(long placeId, int limit, String cursor) {
        if (limit < 1 || limit > 100) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "limit должен быть от 1 до 100");
        }
        var before = cursor == null ? new ReviewCursor(null, 0) : ReviewCursor.parse(cursor);
        var rows = reviews.findForPlace(placeId, before.createdAt(), before.id(), limit + 1);
        if (rows.isEmpty()) {
            catalog.requirePlace(placeId);
        }

        String nextCursor = null;
        if (rows.size() > limit) {
            var last = rows.get(limit - 1);
            nextCursor = last.review().createdAt() + "/" + last.id();
        }
        return new Page(rows.stream().limit(limit).map(PlaceReviewRow::review).toList(), nextCursor);
    }

    public record Page(List<OrderReview> items, String nextCursor) {
    }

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
