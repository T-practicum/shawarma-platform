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
import shawarma.business.kitchen.persistence.KitchenOrderItemEntity;
import shawarma.business.kitchen.persistence.KitchenOrderItemRepository;
import shawarma.business.kitchen.persistence.KitchenOrderStatusRepository;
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
	private final KitchenOrderStatusRepository updates;
	private final KitchenOrderItemRepository items;
	private final Clock clock;
	private final BusinessMetrics metrics;

	@PreAuthorize("hasAnyRole('COOK', 'MANAGER')")
	@Transactional
	public KitchenOrderView updateStatus(long orderId, OrderStatus target, CancellationReason reason, String comment) {
		validateRequest(target, reason, comment);

		long placeId = access.currentPlaceId();
		var current = updates.lock(orderId, placeId).orElseThrow(() -> checkAccessOrNotFound(orderId));

		Instant now = clock.instant();
		if (!OrderStatusRules.canTransition(current.status(), target)) {
			throw new ApiException(ErrorCode.ORDER_STATUS_TRANSITION_NOT_ALLOWED,
					"Невозможно перевести заказ из " + current.status() + " в " + target);
		}
		if (target == OrderStatus.CANCELLED && !OrderStatusRules.canCancel(current.status(), reason, current.readyAt(), now)) {
			throw new ApiException(ErrorCode.CANCELLATION_NOT_ALLOWED,
					"Причина отмены не подходит статусу или сроку заказа");
		}

		saveNewStatus(orderId, placeId, current.status(), target, reason, comment, now);
		KitchenOrderView view = loadOrderView(orderId, placeId);
		metrics.recordOrderStatusTransition(
				placeId, target, reason, view.createdAt(), view.cookingStartedAt(), view.readyAt());
		return view;
	}

	private static void validateRequest(OrderStatus target, CancellationReason reason, String comment) {
		// нельзя перевести заказ в начальные статусы CREATED или ACCEPTED, для возвращения 400 вместо 409 на canTransition()
		boolean isInvalidTarget = target == null || target == OrderStatus.CREATED || target == OrderStatus.ACCEPTED;
		// при отмене причина обязательна, при обычных статусах причину и комментарий передавать нельзя
		boolean isMissingCancelReason = target == OrderStatus.CANCELLED && reason == null;
		boolean hasUnexpectedCancelDetails = target != OrderStatus.CANCELLED && (reason != null || comment != null);

		if (isInvalidTarget || isMissingCancelReason || hasUnexpectedCancelDetails) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "Недопустимый статус или сведения об отмене");
		}
		if (comment != null && comment.codePointCount(0, comment.length()) > MAX_CANCELLATION_COMMENT_LENGTH) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR,
					"Комментарий отмены не должен превышать " + MAX_CANCELLATION_COMMENT_LENGTH + " символов Unicode");
		}
	}

	private ApiException checkAccessOrNotFound(long orderId) {
		// чужой заказ - выбросит 403, отсутствующий - вернёт 404
		updates.findPlaceId(orderId).ifPresent(access::checkAccess);
		return new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Заказ не найден");
	}

	private void saveNewStatus(
			long orderId, long placeId, OrderStatus currentStatus,
			OrderStatus target, CancellationReason reason, String comment, Instant now) {

		int updatedRows = target == OrderStatus.CANCELLED
				? updates.cancel(orderId, placeId, currentStatus, reason, comment, now)
				: updates.transition(orderId, placeId, currentStatus, target, now);

		if (updatedRows != 1) {
			throw new ApiException(ErrorCode.ORDER_STATUS_TRANSITION_NOT_ALLOWED, "Статус заказа изменился");
		}
	}

	private KitchenOrderView loadOrderView(long orderId, long placeId) {
		var order = updates.reloadLockedOrder(orderId);
		var snapshots = items.findAllByPlaceIdAndOrderIds(placeId, List.of(orderId)).stream()
				.map(KitchenOrderItemEntity::toSnapshot)
				.toList();

		return new KitchenOrderView(
				order.getId(),
				order.getPlaceId(),
				order.getCreatedAt(),
				order.getCookingStartedAt(),
				order.getReadyAt(),
				order.getCompletedAt(),
				order.getCancelledAt(),
				order.getCancellationReason(),
				order.getCancellationComment(),
				order.getStatus(),
				order.getOrderType(),
				order.getCustomerName(),
				order.getTotalAmount(),
				snapshots);
	}
}