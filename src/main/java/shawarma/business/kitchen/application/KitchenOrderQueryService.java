package shawarma.business.kitchen.application;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.kitchen.persistence.KitchenOrderItemRepository;
import shawarma.business.kitchen.persistence.KitchenOrderItemRepository.OrderItemRow;
import shawarma.business.kitchen.persistence.KitchenOrderRepository;
import shawarma.business.kitchen.persistence.KitchenOrderRepository.OrderRow;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.shared.order.OrderStatus;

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
        var order = orders.findByIdAndPlaceId(orderId, placeId).orElseThrow(() -> checkAccessOrNotFound(orderId));
        var snapshots = items.findAllByPlaceIdAndOrderIds(placeId, List.of(orderId)).stream()
                .map(OrderItemRow::snapshot)
                .toList();
        return KitchenOrderView.from(order, snapshots);
    }

    private ApiException checkAccessOrNotFound(long orderId) {
        orders.findPlaceId(orderId).ifPresent(access::checkAccess);
        return new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Заказ не найден");
    }

    @PreAuthorize("hasAnyRole('COOK', 'MANAGER')")
    @Transactional(readOnly = true)
    public List<KitchenOrderView> getQueue(long placeId, OrderStatus status) {
        access.checkAccess(placeId);
        if (status != null
                && status != OrderStatus.ACCEPTED
                && status != OrderStatus.COOKING
                && status != OrderStatus.READY) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Фильтр допускает только ACCEPTED, COOKING или READY");
        }

        var activeOrders =
                status == null ? orders.findActiveByPlaceId(placeId) : orders.findByPlaceIdAndStatus(placeId, status);
        if (activeOrders.isEmpty()) {
            return List.of();
        }

        var orderIds = activeOrders.stream().map(OrderRow::id).toList();
        var itemsByOrder = items.findAllByPlaceIdAndOrderIds(placeId, orderIds).stream()
                .collect(groupingBy(OrderItemRow::orderId, mapping(OrderItemRow::snapshot, toList())));

        return activeOrders.stream()
                .map(order -> KitchenOrderView.from(order, itemsByOrder.getOrDefault(order.id(), List.of())))
                .toList();
    }
}
