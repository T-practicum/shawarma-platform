package shawarma.business.kitchen.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static shawarma.support.BusinessTestFixtures.order;
import static shawarma.support.BusinessTestFixtures.orderItem;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.access.AccessDeniedException;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.kitchen.persistence.KitchenOrderItemRepository;
import shawarma.business.kitchen.persistence.KitchenOrderRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.shared.order.OrderStatus;

class KitchenOrderQueryServiceTest {

    private final PlaceAccessGuard access = mock(PlaceAccessGuard.class);
    private final KitchenOrderRepository orders = mock(KitchenOrderRepository.class);
    private final KitchenOrderItemRepository items = mock(KitchenOrderItemRepository.class);
    private final KitchenOrderQueryService service = new KitchenOrderQueryService(access, orders, items);

    @Test
    void queueGroupsSnapshotsWithoutChangingOrderSequence() {
        when(orders.findActiveByPlaceId(1L))
                .thenReturn(List.of(
                        order(10, 1, OrderStatus.ACCEPTED),
                        order(11, 1, OrderStatus.COOKING),
                        order(12, 1, OrderStatus.READY)));
        var firstItem = orderItem(10);
        var secondItem = orderItem(11);
        when(items.findAllByPlaceIdAndOrderIds(1L, List.of(10L, 11L, 12L))).thenReturn(List.of(secondItem, firstItem));

        var result = service.getQueue(1, null);
        assertThat(result).extracting(KitchenOrderView::orderId).containsExactly(10L, 11L, 12L);
        assertThat(result.get(0).items()).containsExactly(firstItem.snapshot());
        assertThat(result.get(1).items()).containsExactly(secondItem.snapshot());
        assertThat(result.get(2).items()).isEmpty();
        assertThat(result.get(0).totalAmount()).isEqualByComparingTo("500.20");
        assertThat(result.get(0).items().getFirst().menuItemId()).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = OrderStatus.class,
            names = {"CREATED", "COMPLETED", "CANCELLED"})
    void rejectsNonQueueStatusesBeforeReadingOrders(OrderStatus status) {
        assertThatThrownBy(() -> service.getQueue(1, status))
                .isInstanceOfSatisfying(
                        ApiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verifyNoInteractions(orders, items);
    }

    @Test
    void emptyQueueDoesNotLoadItems() {
        assertThat(service.getQueue(1, null)).isEmpty();
        verifyNoInteractions(items);
    }

    @Test
    void foreignQueueIsRejectedBeforeReadingOrders() {
        doThrow(new AccessDeniedException("Чужая точка")).when(access).checkAccess(2L);
        assertThatThrownBy(() -> service.getQueue(2, null)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(orders, items);
    }

    @Test
    void orderCardLoadsOnlyCurrentPlaceAndSavedSnapshots() {
        when(access.currentPlaceId()).thenReturn(1L);
        when(orders.findByIdAndPlaceId(10L, 1L)).thenReturn(Optional.of(order(10, 1, OrderStatus.COMPLETED)));
        var snapshot = orderItem(10);
        when(items.findAllByPlaceIdAndOrderIds(1L, List.of(10L))).thenReturn(List.of(snapshot));
        var result = service.getOrder(10);
        assertThat(result.status()).isEqualTo(OrderStatus.COMPLETED);
        assertThat(result.customerName()).isEqualTo("Имя из заказа");
        assertThat(result.items()).containsExactly(snapshot.snapshot());
    }

    @Test
    void missingOrderReturnsNotFoundWithoutReadingItems() {
        when(access.currentPlaceId()).thenReturn(1L);
        assertThatThrownBy(() -> service.getOrder(10))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        verifyNoInteractions(items);
    }

    @Test
    void foreignOrderIsRejectedWithoutReadingItems() {
        when(access.currentPlaceId()).thenReturn(1L);
        when(orders.findPlaceId(10L)).thenReturn(Optional.of(2L));
        doThrow(new AccessDeniedException("Чужой заказ")).when(access).checkAccess(2L);
        assertThatThrownBy(() -> service.getOrder(10)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(items);
    }
}
