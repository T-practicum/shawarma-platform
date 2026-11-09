package shawarma.business.kitchen.application;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.kitchen.persistence.KitchenOrderEntity;
import shawarma.business.kitchen.persistence.KitchenOrderItemEntity;
import shawarma.business.kitchen.persistence.KitchenOrderItemRepository;
import shawarma.business.kitchen.persistence.KitchenOrderRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.shared.order.OrderStatus;

import static java.util.stream.Collectors.groupingBy;

@Service
@RequiredArgsConstructor
public class KitchenOrderQueryService {

	private final PlaceAccessGuard access;
	private final KitchenOrderRepository orders;
	private final KitchenOrderItemRepository items;

	@PreAuthorize("hasAnyRole('COOK', 'MANAGER')")
	@Transactional(readOnly = true)
	public KitchenOrderView getOrder(long orderId) {
		long placeId = access.currentPlaceId();
		var order = orders.findByIdAndPlaceId(orderId, placeId)
				.orElseThrow(() -> checkAccessOrNotFound(orderId));
		return toView(order, items.findAllByPlaceIdAndOrderIds(placeId, List.of(orderId)));
	}

	private ApiException checkAccessOrNotFound(long orderId) {
		orders.findPlaceId(orderId).ifPresent(access::checkAccess);
		return new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Заказ не найден");
	}

	@PreAuthorize("hasAnyRole('COOK', 'MANAGER')")
	@Transactional(readOnly = true)
	public List<KitchenOrderView> getQueue(long placeId, OrderStatus status) {
		access.checkAccess(placeId);
		if (status != null && status != OrderStatus.ACCEPTED && status != OrderStatus.COOKING && status != OrderStatus.READY) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "Фильтр допускает только ACCEPTED, COOKING или READY");
		}

		var activeOrders = status == null
				? orders.findActiveByPlaceId(placeId)
				: orders.findByPlaceIdAndStatusOrderByCreatedAtAscIdAsc(placeId, status);
		if (activeOrders.isEmpty()) {
			return List.of();
		}

		var orderIds = activeOrders.stream().map(KitchenOrderEntity::getId).toList();
		var itemsByOrder = items.findAllByPlaceIdAndOrderIds(placeId, orderIds).stream()
				.collect(groupingBy(KitchenOrderItemEntity::getOrderId));

		return activeOrders.stream()
				.map(order -> toView(order, itemsByOrder.getOrDefault(order.getId(), List.of())))
				.toList();
	}

	private static KitchenOrderView toView(KitchenOrderEntity order, List<KitchenOrderItemEntity> items) {
		return new KitchenOrderView(order.getId(), order.getPlaceId(), order.getCreatedAt(), order.getCookingStartedAt(),
				order.getReadyAt(), order.getCompletedAt(), order.getCancelledAt(), order.getCancellationReason(),
				order.getCancellationComment(), order.getStatus(), order.getOrderType(), order.getCustomerName(),
				order.getTotalAmount(), items.stream().map(KitchenOrderItemEntity::toSnapshot).toList());
	}
}
