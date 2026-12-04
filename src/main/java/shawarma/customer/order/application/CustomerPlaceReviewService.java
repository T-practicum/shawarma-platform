package shawarma.customer.order.application;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.pagination.TimeIdCursor;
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
        var before = TimeIdCursor.parse(cursor, "Некорректный курсор отзывов");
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

        public Page {
            items = List.copyOf(items);
        }
    }
}
