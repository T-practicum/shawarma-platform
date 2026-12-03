
package shawarma.customer.order.application;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.customer.order.domain.OrderReview;
import shawarma.customer.order.persistence.CustomerOrderEntity;
import shawarma.customer.order.persistence.CustomerOrderItemEntity;
import shawarma.customer.order.persistence.CustomerOrderItemRepository;
import shawarma.customer.order.persistence.CustomerOrderRepository;
import shawarma.customer.order.persistence.OrderReviewRepository;
import shawarma.customer.order.persistence.OrderReviewRepository.CompletedOrderRow;
import shawarma.shared.order.OrderStatus;

import java.time.DateTimeException;
import java.time.OffsetDateTime;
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
    private final OrderReviewRepository reviewRepository;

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

    public CompletedOrders getCompletedOrders(long userId, int limit, String cursor) {
        if (limit < 1 || limit > 100) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "limit должен быть от 1 до 100");
        }
        var before = cursor == null ? new CompletedOrderCursor(null, 0) : CompletedOrderCursor.parse(cursor);
        var rows = reviewRepository.findCompleted(userId, before.createdAt(), before.orderId(), limit + 1);
        if (rows.size() <= limit) {
            return new CompletedOrders(rows, null);
        }
        var last = rows.get(limit - 1);
        return new CompletedOrders(rows.subList(0, limit), last.createdAt() + "/" + last.orderId());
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
                        ),
                        null
                ))
                .toList();
    }

    private CustomerOrderView toView(CustomerOrderEntity order) {
        List<CustomerOrderItemEntity> items =
                orderItemRepository.findByOrderIdOrderByIdAsc(
                        order.getId()
                );

        var review = order.getStatus() == OrderStatus.COMPLETED
                ? reviewRepository.findByOrderIdAndUserId(order.getId(), order.getUserId()).orElse(null)
                : null;
        return createView(order, items, review);
    }

    private CustomerOrderView createView(
            CustomerOrderEntity order,
            List<CustomerOrderItemEntity> items,
            OrderReview review
    ) {
        return new CustomerOrderView(
                order.getId(),
                order.getPlaceId(),
                order.getStatus(),
                order.getOrderType(),
                order.getCustomerName(),
                order.getTotalAmount(),
                order.getDiscountAmount(),
                order.getCancellationReason(),
                order.getCancellationComment(),
                order.getCreatedAt(),
                order.getCookingStartedAt(),
                order.getReadyAt(),
                order.getCompletedAt(),
                order.getCancelledAt(),
                review,
                items.stream()
                        .map(CustomerOrderItemEntity::toSnapshot)
                        .toList()
        );
    }

    public record CompletedOrders(List<CompletedOrderRow> items, String nextCursor) {
    }

    private record CompletedOrderCursor(OffsetDateTime createdAt, long orderId) {
        static CompletedOrderCursor parse(String cursor) {
            var parts = cursor.split("/", 2);
            try {
                if (parts.length == 2) {
                    var timestamp = OffsetDateTime.parse(parts[0]);
                    long id = Long.parseLong(parts[1]);
                    if (id > 0 && timestamp.getYear() >= 1 && timestamp.getYear() <= 9999) {
                        return new CompletedOrderCursor(timestamp, id);
                    }
                }
            } catch (DateTimeException | NumberFormatException ignored) {
                // Все некорректные курсоры дают одну и ту же ошибку запроса.
            }
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректный курсор завершённых заказов");
        }
    }
}
