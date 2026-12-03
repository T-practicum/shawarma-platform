package shawarma.customer.order.application;

import java.time.Clock;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.validation.TextValidation;
import shawarma.customer.order.domain.OrderReview;
import shawarma.customer.order.persistence.CustomerOrderRepository;
import shawarma.customer.order.persistence.OrderReviewRepository;
import shawarma.shared.order.OrderStatus;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_CUSTOMER')")
public class OrderReviewService {

    private final CustomerOrderRepository orders;
    private final OrderReviewRepository reviews;
    private final Clock clock;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Submission submit(long userId, long orderId, int rating, String comment) {
        if (rating < 1 || rating > 5) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Оценка должна быть от 1 до 5");
        }
        TextValidation.validateDatabaseText(comment);
        if (comment != null && comment.codePointCount(0, comment.length()) > OrderReview.MAX_COMMENT_CODE_POINTS) {
            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "Комментарий не должен превышать " + OrderReview.MAX_COMMENT_CODE_POINTS
                            + " кодовых точек Unicode");
        }
        String savedComment = comment == null || comment.isBlank() ? null : comment;
        var order = orders.findByIdAndUserId(orderId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Заказ не найден"));
        if (order.getStatus() != OrderStatus.COMPLETED) {
            throw new ApiException(ErrorCode.ORDER_NOT_REVIEWABLE, "Оценить можно только завершённый заказ");
        }

        var inserted = reviews.insert(order, rating, savedComment, clock.instant());
        if (inserted.isPresent()) {
            return new Submission(inserted.get(), true);
        }

        // Отдельный запрос видит отзыв, который успела сохранить параллельная транзакция.
        var existing = reviews.findByOrderIdAndUserId(orderId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.ORDER_ALREADY_REVIEWED, "Заказ уже оценён"));
        if (existing.rating() != rating || !Objects.equals(existing.comment(), savedComment)) {
            throw new ApiException(ErrorCode.ORDER_ALREADY_REVIEWED, "Заказ уже оценён");
        }
        return new Submission(existing, false);
    }

    public record Submission(OrderReview review, boolean created) {}
}
