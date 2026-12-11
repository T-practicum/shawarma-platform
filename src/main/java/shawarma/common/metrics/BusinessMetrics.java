package shawarma.common.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import shawarma.common.error.ErrorCode;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.OrderStatus;

/** Бизнес-метрики заказов, кухни, точек, стоп-листа и аутентификации для Prometheus. */
@Component
@RequiredArgsConstructor
public class BusinessMetrics {

    private static final String PLACE_ID_TAG = "place_id";

    private final MeterRegistry registry;

    /** Фиксирует оформленный заказ и его сумму после фиксации транзакции. */
    public void recordOrderCreated(long placeId, BigDecimal totalAmount) {
        String place = Long.toString(placeId);
        runAfterCommit(() -> {
            increment(
                    "shawarma.orders.created", "Количество успешно оформленных заказов по точкам", PLACE_ID_TAG, place);
            if (totalAmount != null) {
                DistributionSummary.builder("shawarma.order.amount")
                        .description("Распределение суммы оформленных заказов в рублях")
                        .baseUnit("rub")
                        .publishPercentileHistogram()
                        .tag(PLACE_ID_TAG, place)
                        .register(registry)
                        .record(totalAmount.doubleValue());
            }
        });
    }

    /** Фиксирует бизнес-отказ при попытке оформить заказ (сразу, до отката транзакции). */
    public void recordOrderRejected(ErrorCode errorCode) {
        if (errorCode == null) {
            return;
        }
        increment(
                "shawarma.orders.rejected",
                "Количество отклонённых попыток оформления заказа по причине",
                "reason",
                errorCode.name());
    }

    /** Фиксирует смену статуса заказа, причину отмены и время ожидания/готовки после коммита. */
    public void recordOrderStatusTransition(
            long placeId,
            OrderStatus target,
            CancellationReason reason,
            Instant createdAt,
            Instant cookingStartedAt,
            Instant readyAt) {

        String place = Long.toString(placeId);
        runAfterCommit(() -> {
            increment(
                    "shawarma.orders.status.transitions",
                    "Количество переходов заказов по статусам кухни",
                    PLACE_ID_TAG,
                    place,
                    "status",
                    target.name());

            if (target == OrderStatus.CANCELLED && reason != null) {
                increment(
                        "shawarma.orders.cancelled",
                        "Количество отменённых заказов по точкам и причинам",
                        PLACE_ID_TAG,
                        place,
                        "reason",
                        reason.name());
            }

            if (target == OrderStatus.COOKING) {
                recordDuration(
                        "shawarma.orders.queue.wait",
                        "Время ожидания заказа в очереди до начала приготовления",
                        place,
                        createdAt,
                        cookingStartedAt);
            } else if (target == OrderStatus.READY) {
                recordDuration(
                        "shawarma.orders.cooking.duration",
                        "Длительность приготовления заказа на кухне",
                        place,
                        cookingStartedAt,
                        readyAt);
            }
        });
    }

    /** Фиксирует постановку точки на паузу. */
    public void recordPlacePaused(long placeId) {
        increment(
                "shawarma.place.pause.events",
                "События паузы и возобновления приёма заказов точками",
                PLACE_ID_TAG,
                Long.toString(placeId),
                "action",
                "pause");
    }

    /** Фиксирует возобновление приёма заказов точкой. */
    public void recordPlaceResumed(long placeId) {
        increment(
                "shawarma.place.pause.events",
                "События паузы и возобновления приёма заказов точками",
                PLACE_ID_TAG,
                Long.toString(placeId),
                "action",
                "resume");
    }

    /** Фиксирует изменение доступности одной позиции или модификатора в стоп-листе после коммита. */
    public void recordStopListChange(long placeId, String itemType, boolean available) {
        String place = Long.toString(placeId);
        String action = available ? "enabled" : "disabled";
        runAfterCommit(() -> increment(
                "shawarma.stoplist.changes",
                "Изменения доступности блюд и модификаторов в стоп-листе",
                PLACE_ID_TAG,
                place,
                "item_type",
                itemType,
                "action",
                action));
    }

    /** Фиксирует успешную регистрацию нового клиента после коммита. */
    public void recordCustomerRegistered() {
        runAfterCommit(() -> increment("shawarma.customer.registrations", "Количество успешных регистраций клиентов"));
    }

    /** Фиксирует попытку входа клиента. */
    public void recordCustomerLogin(boolean success) {
        recordLogin("customer", success);
    }

    /** Фиксирует успешный вход клиента после коммита сессии. */
    public void recordCustomerLoginAfterCommit() {
        runAfterCommit(() -> recordCustomerLogin(true));
    }

    /** Фиксирует попытку входа сотрудника. */
    public void recordEmployeeLogin(boolean success) {
        recordLogin("employee", success);
    }

    private void recordLogin(String actor, boolean success) {
        increment(
                "shawarma.auth.logins",
                "Попытки входа клиентов и сотрудников по результату",
                "actor",
                actor,
                "result",
                success ? "success" : "failure");
    }

    private void increment(String name, String description, String... tags) {
        Counter.builder(name)
                .description(description)
                .tags(tags)
                .register(registry)
                .increment();
    }

    private void recordDuration(String name, String description, String placeId, Instant start, Instant end) {
        if (start == null || end == null || end.isBefore(start)) {
            return;
        }
        // publishPercentileHistogram() публикует корзины (_bucket), чтобы Prometheus мог считать p95/p99.
        // Пример: histogram_quantile(0.95, sum by (le) (rate(shawarma_orders_cooking_duration_seconds_bucket[15m])))
        Timer.builder(name)
                .description(description)
                .publishPercentileHistogram()
                .tag(PLACE_ID_TAG, placeId)
                .register(registry)
                .record(Duration.between(start, end));
    }

    /**
     * Выполняет запись метрики только после успешного commit транзакции БД.
     * Пример: если при создании заказа транзакция откатилась из-за ошибки БД, счётчик заказов не увеличится.
     */
    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
            return;
        }
        action.run();
    }
}
