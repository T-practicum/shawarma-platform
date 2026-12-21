package shawarma.business.kitchen.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static shawarma.support.BusinessTestFixtures.NOW;
import static shawarma.support.BusinessTestFixtures.order;
import static shawarma.support.BusinessTestFixtures.orderItem;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.kitchen.persistence.KitchenOrderItemRepository;
import shawarma.business.kitchen.persistence.KitchenOrderRepository;
import shawarma.business.kitchen.persistence.KitchenOrderRepository.LockedOrder;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.metrics.BusinessMetrics;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;

class KitchenOrderStatusServiceTest {

    private final PlaceAccessGuard access = mock(PlaceAccessGuard.class);
    private final KitchenOrderRepository updates = mock(KitchenOrderRepository.class);
    private final KitchenOrderItemRepository items = mock(KitchenOrderItemRepository.class);
    private final Clock clock = mock(Clock.class);
    private final BusinessMetrics metrics = new BusinessMetrics(new SimpleMeterRegistry());
    private final KitchenOrderStatusService service = new KitchenOrderStatusService(
            access,
            updates,
            items,
            clock,
            metrics,
            mock(shawarma.business.kitchen.persistence.OrderStatusEventRepository.class));

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void rejectsInvalidRequestBeforeAccessOrRepositoryCalls(
            OrderStatus target, CancellationReason reason, String comment) {
        assertError(() -> service.updateStatus(10, target, reason, comment), ErrorCode.VALIDATION_ERROR);
        verifyNoInteractions(access, updates, items, clock);
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of(null, null, null),
                Arguments.of(OrderStatus.CREATED, null, null),
                Arguments.of(OrderStatus.ACCEPTED, null, null),
                Arguments.of(OrderStatus.CANCELLED, null, null),
                Arguments.of(OrderStatus.COOKING, CancellationReason.OUT_OF_STOCK, null),
                Arguments.of(OrderStatus.READY, null, ""),
                Arguments.of(OrderStatus.CANCELLED, CancellationReason.OUT_OF_STOCK, "a".repeat(501)),
                Arguments.of(OrderStatus.CANCELLED, CancellationReason.OUT_OF_STOCK, "🙂".repeat(501)));
    }

    @ParameterizedTest
    @MethodSource("validTransitions")
    void successfulTransitionUsesServerTimeAndReturnsStoredSnapshots(OrderStatus current, OrderStatus target) {
        lock(current);
        var saved = order(10, 1, target);
        when(updates.transition(10L, 1L, current, target, NOW)).thenReturn(Optional.of(saved));
        var snapshot = orderItem(10);
        when(items.findAllByPlaceIdAndOrderIds(1L, List.of(10L))).thenReturn(List.of(snapshot));

        var result = service.updateStatus(10, target, null, null);
        assertThat(result)
                .isEqualTo(new KitchenOrderView(
                        10,
                        1,
                        saved.createdAt(),
                        saved.cookingStartedAt(),
                        saved.readyAt(),
                        saved.completedAt(),
                        null,
                        null,
                        null,
                        target,
                        saved.orderType(),
                        saved.customerName(),
                        saved.totalAmount(),
                        List.of(snapshot.snapshot())));
        var sequence = inOrder(updates, clock);
        sequence.verify(updates).lock(10L, 1L);
        sequence.verify(clock).instant();
        sequence.verify(updates).transition(10L, 1L, current, target, NOW);
        sequence.verifyNoMoreInteractions();
    }

    static Stream<Arguments> validTransitions() {
        return Stream.of(
                Arguments.of(OrderStatus.ACCEPTED, OrderStatus.COOKING),
                Arguments.of(OrderStatus.COOKING, OrderStatus.READY),
                Arguments.of(OrderStatus.READY, OrderStatus.COMPLETED));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "🙂"})
    void cancellationAcceptsFiveHundredUnicodeCodePointsWithoutChangingComment(String character) {
        lock(OrderStatus.COOKING);
        String comment = character.repeat(500);
        var saved = order(10, 1, OrderStatus.CANCELLED, CancellationReason.OUT_OF_STOCK, comment);
        when(updates.cancel(10L, 1L, OrderStatus.COOKING, CancellationReason.OUT_OF_STOCK, comment, NOW))
                .thenReturn(Optional.of(saved));
        var result = service.updateStatus(10, OrderStatus.CANCELLED, CancellationReason.OUT_OF_STOCK, comment);
        assertThat(result.cancelledAt()).isEqualTo(NOW);
        assertThat(result.cancellationReason()).isEqualTo(CancellationReason.OUT_OF_STOCK);
        assertThat(result.cancellationComment()).isEqualTo(comment);
    }

    @Test
    void noShowUsesLockedReadyTimeAndTimeReadAfterLock() {
        lock(OrderStatus.READY);
        when(updates.lock(10L, 1L)).thenReturn(Optional.of(new LockedOrder(OrderStatus.READY, NOW.minusSeconds(1800))));
        when(updates.cancel(10L, 1L, OrderStatus.READY, CancellationReason.CLIENT_NO_SHOW, null, NOW))
                .thenReturn(Optional.of(order(10, 1, OrderStatus.CANCELLED, CancellationReason.CLIENT_NO_SHOW, null)));
        service.updateStatus(10, OrderStatus.CANCELLED, CancellationReason.CLIENT_NO_SHOW, null);
        var sequence = inOrder(updates, clock);
        sequence.verify(updates).lock(10L, 1L);
        sequence.verify(clock).instant();
        sequence.verify(updates).cancel(10L, 1L, OrderStatus.READY, CancellationReason.CLIENT_NO_SHOW, null, NOW);
    }

    @Test
    void forbiddenTransitionDoesNotWriteOrLoadItems() {
        lock(OrderStatus.COMPLETED);
        assertError(
                () -> service.updateStatus(10, OrderStatus.COOKING, null, null),
                ErrorCode.ORDER_STATUS_TRANSITION_NOT_ALLOWED);
        verify(updates).lock(10L, 1L);
        verifyNoMoreInteractions(updates);
        verifyNoInteractions(items);
    }

    @Test
    void cancellationReasonForWrongStageDoesNotWrite() {
        lock(OrderStatus.COOKING);
        assertError(
                () -> service.updateStatus(10, OrderStatus.CANCELLED, CancellationReason.CLIENT_CANCELLED, null),
                ErrorCode.CANCELLATION_NOT_ALLOWED);
        verify(updates).lock(10L, 1L);
        verifyNoMoreInteractions(updates);
        verifyNoInteractions(items);
    }

    @Test
    void failedConditionalTransitionDoesNotLoadResponse() {
        lock(OrderStatus.ACCEPTED);
        when(updates.transition(10L, 1L, OrderStatus.ACCEPTED, OrderStatus.COOKING, NOW))
                .thenReturn(Optional.empty());

        assertError(
                () -> service.updateStatus(10, OrderStatus.COOKING, null, null),
                ErrorCode.ORDER_STATUS_TRANSITION_NOT_ALLOWED);
        verify(updates).transition(10L, 1L, OrderStatus.ACCEPTED, OrderStatus.COOKING, NOW);
        verify(updates).lock(10L, 1L);
        verifyNoMoreInteractions(updates);
        verifyNoInteractions(items);
    }

    @Test
    void failedConditionalCancellationDoesNotLoadResponse() {
        lock(OrderStatus.ACCEPTED);
        when(updates.cancel(10L, 1L, OrderStatus.ACCEPTED, CancellationReason.OUT_OF_STOCK, null, NOW))
                .thenReturn(Optional.empty());

        assertError(
                () -> service.updateStatus(10, OrderStatus.CANCELLED, CancellationReason.OUT_OF_STOCK, null),
                ErrorCode.ORDER_STATUS_TRANSITION_NOT_ALLOWED);
        verify(updates).cancel(10L, 1L, OrderStatus.ACCEPTED, CancellationReason.OUT_OF_STOCK, null, NOW);
        verify(updates).lock(10L, 1L);
        verifyNoMoreInteractions(updates);
        verifyNoInteractions(items);
    }

    @Test
    void missingOrderReturnsNotFoundWithoutReadingTimeOrItems() {
        when(access.currentPlaceId()).thenReturn(1L);
        assertError(() -> service.updateStatus(10, OrderStatus.COOKING, null, null), ErrorCode.RESOURCE_NOT_FOUND);
        verifyNoInteractions(clock, items);
    }

    @Test
    void foreignOrderIsRejectedWithoutReadingTimeOrItems() {
        when(access.currentPlaceId()).thenReturn(1L);
        when(updates.findPlaceId(10L)).thenReturn(Optional.of(2L));
        doThrow(new AccessDeniedException("Чужой заказ")).when(access).checkAccess(2L);
        assertThatThrownBy(() -> service.updateStatus(10, OrderStatus.COOKING, null, null))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(clock, items);
    }

    private void lock(OrderStatus status) {
        when(access.currentPlaceId()).thenReturn(1L);
        when(updates.lock(10L, 1L)).thenReturn(Optional.of(new LockedOrder(status, null)));
        when(clock.instant()).thenReturn(NOW);
    }

    private static void assertError(Runnable operation, ErrorCode code) {
        assertThatThrownBy(operation::run)
                .isInstanceOfSatisfying(
                        ApiException.class, error -> assertThat(error.getCode()).isEqualTo(code));
    }
}
