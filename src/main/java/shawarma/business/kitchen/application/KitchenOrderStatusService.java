package shawarma.business.kitchen.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.kitchen.domain.OrderStatusRules;
import shawarma.business.kitchen.persistence.KitchenOrderItemRepository;
import shawarma.business.kitchen.persistence.KitchenOrderItemRepository.OrderItemRow;
import shawarma.business.kitchen.persistence.KitchenOrderRepository;
import shawarma.business.kitchen.persistence.OrderStatusEventRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.metrics.BusinessMetrics;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;

@Service
@RequiredArgsConstructor
public class KitchenOrderStatusService {

    /** Максимум кодовых точек Unicode, как описано в контракте. */
    public static final int MAX_CANCELLATION_COMMENT_LENGTH = 500;

    private final PlaceAccessGuard access;
    private final KitchenOrderRepository orders;
    private final KitchenOrderItemRepository items;
    private final Clock clock;
    private final BusinessMetrics metrics;
    private final OrderStatusEventRepository events;

    @PreAuthorize("hasAnyRole('COOK', 'MANAGER')")
    @Transactional
    public KitchenOrderView updateStatus(long orderId, OrderStatus target, CancellationReason reason, String comment) {
        validateRequest(target, reason, comment);

        long placeId = access.currentPlaceId();
        var current = orders.lock(orderId, placeId).orElseThrow(() -> checkAccessOrNotFound(orderId));

        Instant now = clock.instant();
        if (!OrderStatusRules.canTransition(current.status(), target)) {
            throw new ApiException(
                    ErrorCode.ORDER_STATUS_TRANSITION_NOT_ALLOWED,
                    "Невозможно перевести заказ из " + current.status() + " в " + target);
        }
        if (target == OrderStatus.CANCELLED
                && !OrderStatusRules.canCancel(current.status(), reason, current.readyAt(), now)) {
            throw new ApiException(
                    ErrorCode.CANCELLATION_NOT_ALLOWED, "Причина отмены не подходит статусу или сроку заказа");
        }

        var updated = target == OrderStatus.CANCELLED
                ? orders.cancel(orderId, placeId, current.status(), reason, comment, now)
                : orders.transition(orderId, placeId, current.status(), target, now);
        var order = updated.orElseThrow(
                () -> new ApiException(ErrorCode.ORDER_STATUS_TRANSITION_NOT_ALLOWED, "Статус заказа изменился"));
        var snapshots = items.findAllByPlaceIdAndOrderIds(placeId, List.of(orderId)).stream()
                .map(OrderItemRow::snapshot)
                .toList();
        KitchenOrderView view = KitchenOrderView.from(order, snapshots);
        events.append(orderId, order.status(), now, order.cancellationReason());
        metrics.recordOrderStatusTransition(
                placeId, target, reason, view.createdAt(), view.cookingStartedAt(), view.readyAt());
        return view;
    }

    private static void validateRequest(OrderStatus target, CancellationReason reason, String comment) {
        // нельзя перевести заказ в начальные статусы CREATED или ACCEPTED, для возвращения 400 вместо 409 на
        // canTransition()
        boolean isInvalidTarget = target == null || target == OrderStatus.CREATED || target == OrderStatus.ACCEPTED;
        // при отмене причина обязательна, при обычных статусах причину и комментарий передавать нельзя
        boolean isMissingCancelReason = target == OrderStatus.CANCELLED && reason == null;
        boolean hasUnexpectedCancelDetails = target != OrderStatus.CANCELLED && (reason != null || comment != null);

        if (isInvalidTarget || isMissingCancelReason || hasUnexpectedCancelDetails) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Недопустимый статус или сведения об отмене");
        }
        if (comment != null && comment.codePointCount(0, comment.length()) > MAX_CANCELLATION_COMMENT_LENGTH) {
            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "Комментарий отмены не должен превышать " + MAX_CANCELLATION_COMMENT_LENGTH + " символов Unicode");
        }
    }

    private ApiException checkAccessOrNotFound(long orderId) {
        // чужой заказ - выбросит 403, отсутствующий - вернёт 404
        orders.findPlaceId(orderId).ifPresent(access::checkAccess);
        return new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Заказ не найден");
    }
}
