
package shawarma.customer.order.application;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.customer.order.persistence.CustomerOrderEntity;
import shawarma.customer.order.persistence.CustomerOrderItemEntity;
import shawarma.customer.order.persistence.CustomerOrderItemRepository;
import shawarma.customer.order.persistence.CustomerOrderRepository;
import shawarma.shared.order.OrderStatus;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_CUSTOMER')")
@Transactional(readOnly = true)
public class OrderQueryService {

    private final CustomerOrderRepository orderRepository;
    private final CustomerOrderItemRepository orderItemRepository;

    public List<CustomerOrderView> getActiveOrders(Long userId) {
        List<OrderStatus> activeStatuses = List.of(
                OrderStatus.ACCEPTED,
                OrderStatus.COOKING,
                OrderStatus.READY
        );

        List<CustomerOrderEntity> orders =
                orderRepository.findByUserIdAndStatusInOrderByCreatedAtDescIdDesc(
                        userId, activeStatuses
                );

        return toViews(orders);
    }

    public Optional<CustomerOrderView> getLatestOrder(Long userId) {
        return orderRepository
                .findFirstByUserIdOrderByCreatedAtDescIdDesc(userId)
                .map(this::toView);
    }

    public Optional<CustomerOrderView> getOrderById(
            Long orderId, Long userId
    ) {
        return orderRepository
                .findByIdAndUserId(orderId, userId)
                .map(this::toView);
    }

    private List<CustomerOrderView> toViews(
            List<CustomerOrderEntity> orders
    ) {
        if (orders.isEmpty()) {
            return List.of();
        }

        List<Long> orderIds = orders.stream()
                .map(CustomerOrderEntity::getId)
                .toList();

        Map<Long, List<CustomerOrderItemEntity>> itemsByOrder =
                orderItemRepository
                        .findByOrderIdInOrderByOrderIdAscIdAsc(orderIds)
                        .stream()
                        .collect(Collectors.groupingBy(
                                CustomerOrderItemEntity::getOrderId
                        ));

        return orders.stream()
                .map(order -> createView(
                        order,
                        itemsByOrder.getOrDefault(
                                order.getId(), List.of()
                        )
                ))
                .toList();
    }

    private CustomerOrderView toView(CustomerOrderEntity order) {
        List<CustomerOrderItemEntity> items =
                orderItemRepository.findByOrderIdOrderByIdAsc(
                        order.getId()
                );

        return createView(order, items);
    }

    private CustomerOrderView createView(
            CustomerOrderEntity order,
            List<CustomerOrderItemEntity> items
    ) {
        return new CustomerOrderView(
                order.getId(),
                order.getPlaceId(),
                order.getStatus(),
                order.getOrderType(),
                order.getCustomerName(),
                order.getTotalAmount(),
                order.getCancellationReason(),
                order.getCancellationComment(),
                order.getCreatedAt(),
                order.getCookingStartedAt(),
                order.getReadyAt(),
                order.getCompletedAt(),
                order.getCancelledAt(),
                items.stream()
                        .map(CustomerOrderItemEntity::toSnapshot)
                        .toList()
        );
    }
}
