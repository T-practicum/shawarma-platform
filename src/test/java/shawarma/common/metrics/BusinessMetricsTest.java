package shawarma.common.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import shawarma.common.error.ErrorCode;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;

class BusinessMetricsTest {

    private static final String PLACE_ID_TAG = "place_id";

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final BusinessMetrics metrics = new BusinessMetrics(registry);

    @AfterEach
    void clearTransactionSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void recordsOrderCreatedAmountAndRejections() {
        metrics.recordOrderCreated(1L, new BigDecimal("450.50"));
        metrics.recordOrderRejected(ErrorCode.ITEM_UNAVAILABLE);

        assertThat(registry.get("shawarma.orders.created")
                        .tag(PLACE_ID_TAG, "1")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        var amount =
                registry.get("shawarma.order.amount").tag(PLACE_ID_TAG, "1").summary();
        assertThat(amount.count()).isEqualTo(1L);
        assertThat(amount.totalAmount()).isEqualTo(450.50);
        assertThat(registry.get("shawarma.orders.rejected")
                        .tag("reason", "ITEM_UNAVAILABLE")
                        .counter()
                        .count())
                .isEqualTo(1.0);
    }

    @Test
    void recordsStatusTransitionsCancellationsAndDurations() {
        Instant created = Instant.parse("2026-11-08T12:00:00Z");
        Instant cooking = created.plusSeconds(90);
        Instant ready = cooking.plusSeconds(420);

        metrics.recordOrderStatusTransition(2L, OrderStatus.COOKING, null, created, cooking, null);
        metrics.recordOrderStatusTransition(2L, OrderStatus.READY, null, created, cooking, ready);
        metrics.recordOrderStatusTransition(
                2L, OrderStatus.CANCELLED, CancellationReason.OUT_OF_STOCK, created, cooking, ready);

        assertThat(registry.get("shawarma.orders.status.transitions")
                        .tags(PLACE_ID_TAG, "2", "status", "COOKING")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(registry.get("shawarma.orders.status.transitions")
                        .tags(PLACE_ID_TAG, "2", "status", "READY")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(registry.get("shawarma.orders.cancelled")
                        .tags(PLACE_ID_TAG, "2", "reason", "OUT_OF_STOCK")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(registry.get("shawarma.orders.queue.wait")
                        .tag(PLACE_ID_TAG, "2")
                        .timer()
                        .totalTime(TimeUnit.SECONDS))
                .isEqualTo(90.0);
        assertThat(registry.get("shawarma.orders.cooking.duration")
                        .tag(PLACE_ID_TAG, "2")
                        .timer()
                        .totalTime(TimeUnit.SECONDS))
                .isEqualTo(420.0);
    }

    @Test
    void recordsPlacePauseStopListRegistrationsAndLogins() {
        metrics.recordPlacePaused(1L);
        metrics.recordPlaceResumed(1L);
        metrics.recordStopListChange(1L, "MENU_ITEM", false);
        metrics.recordStopListChange(1L, "MENU_ITEM", false);
        metrics.recordCustomerRegistered();
        metrics.recordCustomerLogin(true);
        metrics.recordEmployeeLogin(false);

        assertThat(registry.get("shawarma.place.pause.events")
                        .tags(PLACE_ID_TAG, "1", "action", "pause")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(registry.get("shawarma.place.pause.events")
                        .tags(PLACE_ID_TAG, "1", "action", "resume")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(registry.get("shawarma.stoplist.changes")
                        .tags(PLACE_ID_TAG, "1", "item_type", "MENU_ITEM", "action", "disabled")
                        .counter()
                        .count())
                .isEqualTo(2.0);
        assertThat(registry.find("shawarma.stoplist.changes")
                        .tag("item_type", "MODIFIER")
                        .counter())
                .isNull();
        assertThat(registry.get("shawarma.customer.registrations").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get("shawarma.auth.logins")
                        .tags("actor", "customer", "result", "success")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(registry.get("shawarma.auth.logins")
                        .tags("actor", "employee", "result", "failure")
                        .counter()
                        .count())
                .isEqualTo(1.0);
    }

    @Test
    void defersTransactionalSuccessMetricsUntilCommit() {
        TransactionSynchronizationManager.initSynchronization();
        metrics.recordOrderCreated(1L, new BigDecimal("300.00"));
        metrics.recordOrderRejected(ErrorCode.CART_EMPTY);

        // Успешный счётчик ждёт коммита, а отказ фиксируется сразу.
        assertThat(registry.find("shawarma.orders.created").counter()).isNull();
        assertThat(registry.get("shawarma.orders.rejected")
                        .tag("reason", "CART_EMPTY")
                        .counter()
                        .count())
                .isEqualTo(1.0);

        for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            synchronization.afterCommit();
        }
        assertThat(registry.get("shawarma.orders.created")
                        .tag(PLACE_ID_TAG, "1")
                        .counter()
                        .count())
                .isEqualTo(1.0);
    }
}
