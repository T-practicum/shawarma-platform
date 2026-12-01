
package shawarma.customer.order.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import shawarma.customer.order.persistence.CustomerOrderEntity;
import shawarma.customer.order.persistence.CustomerOrderItemEntity;
import shawarma.customer.order.persistence.CustomerOrderItemRepository;
import shawarma.customer.order.persistence.CustomerOrderRepository;
import shawarma.customer.order.persistence.OrderReviewRepository;
import shawarma.shared.order.OrderItemSnapshot;
import shawarma.shared.order.OrderStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OrderQueryServiceTest {

    private CustomerOrderRepository orders;
    private CustomerOrderItemRepository items;
    private OrderQueryService service;

    @BeforeEach
    void setUp() {
        orders = mock(CustomerOrderRepository.class);
        items = mock(CustomerOrderItemRepository.class);
        service = new OrderQueryService(orders, items, mock(OrderReviewRepository.class));
    }

    @Test
    void activeOrdersUseOnlyActiveStatuses() {
        long userId = 1L;

        service.getActiveOrders(userId);

        verify(orders).findByUserIdAndStatusInOrderByCreatedAtDescIdDesc(
                eq(userId),
                eq(List.of(
                        OrderStatus.ACCEPTED,
                        OrderStatus.COOKING,
                        OrderStatus.READY
                ))
        );
    }

    @Test
    void returnsEmptyListWhenNoActiveOrders() {
        long userId = 1L;

        var result = service.getActiveOrders(userId);

        assertThat(result).isEmpty();
        verifyNoInteractions(items);
    }

    @Test
    void returnsEmptyWhenNoLatestOrder() {
        long userId = 1L;

        var result = service.getLatestOrder(userId);

        assertThat(result).isEmpty();
        verifyNoInteractions(items);
    }

    @Test
    void returnsEmptyWhenOrderIsNotFoundOrNotOwned() {
        long orderId = 10L;
        long userId = 1L;

        var result = service.getOrderById(orderId, userId);

        assertThat(result).isEmpty();
        verify(orders).findByIdAndUserId(orderId, userId);
        verifyNoInteractions(items);
    }

    @ParameterizedTest
    @MethodSource("statuses")
    void returnsOrderWithCorrectStatus(OrderStatus status) {
        long orderId = 10L;
        long userId = 1L;

        CustomerOrderEntity order = mock(CustomerOrderEntity.class);

        when(order.getId()).thenReturn(orderId);
        when(order.getStatus()).thenReturn(status);

        when(orders.findByIdAndUserId(orderId, userId))
                .thenReturn(Optional.of(order));

        when(items.findByOrderIdOrderByIdAsc(orderId))
                .thenReturn(List.of());

        var result = service.getOrderById(orderId, userId);

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().status()).isEqualTo(status);
    }

    static Stream<Arguments> statuses() {
        return Stream.of(OrderStatus.values())
                .map(Arguments::of);
    }

    @Test
    void returnsOrderWithItems() {
        long orderId = 10L;
        long userId = 1L;

        CustomerOrderEntity order = mock(CustomerOrderEntity.class);
        CustomerOrderItemEntity item = mock(CustomerOrderItemEntity.class);

        OrderItemSnapshot snapshot = new OrderItemSnapshot(
                5L,
                "Шаурма",
                new BigDecimal("250.00"),
                2,
                new BigDecimal("500.00"),
                null
        );

        when(order.getId()).thenReturn(orderId);
        when(orders.findByIdAndUserId(orderId, userId))
                .thenReturn(Optional.of(order));

        when(items.findByOrderIdOrderByIdAsc(orderId))
                .thenReturn(List.of(item));

        when(item.toSnapshot()).thenReturn(snapshot);

        var result = service.getOrderById(orderId, userId);

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().items())
                .containsExactly(snapshot);
    }

    @Test
    void loadsItemsForActiveOrdersInOneQuery() {
        long userId = 1L;

        CustomerOrderEntity first = mock(CustomerOrderEntity.class);
        CustomerOrderEntity second = mock(CustomerOrderEntity.class);

        when(first.getId()).thenReturn(10L);
        when(second.getId()).thenReturn(20L);

        when(orders.findByUserIdAndStatusInOrderByCreatedAtDescIdDesc(
                eq(userId), anyList()
        )).thenReturn(List.of(first, second));

        when(items.findByOrderIdInOrderByOrderIdAscIdAsc(
                List.of(10L, 20L)
        )).thenReturn(List.of());

        var result = service.getActiveOrders(userId);

        assertThat(result).hasSize(2);

        verify(items).findByOrderIdInOrderByOrderIdAscIdAsc(
                List.of(10L, 20L)
        );

        verify(items, never()).findByOrderIdOrderByIdAsc(
                org.mockito.ArgumentMatchers.anyLong()
        );
    }
}
