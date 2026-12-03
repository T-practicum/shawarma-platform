package shawarma.support;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.test.util.ReflectionTestUtils;
import shawarma.business.kitchen.persistence.KitchenOrderItemRepository.OrderItemRow;
import shawarma.business.kitchen.persistence.KitchenOrderRepository.OrderRow;
import shawarma.business.menu.persistence.MenuItemEntity;
import shawarma.business.menu.persistence.ModifierEntity;
import shawarma.shared.menu.MenuCategory;
import shawarma.shared.menu.ModifierType;
import shawarma.shared.order.CancellationReason;
import shawarma.shared.order.ModifierSnapshot;
import shawarma.shared.order.OrderItemSnapshot;
import shawarma.shared.order.OrderStatus;
import shawarma.shared.order.OrderType;

/** Объекты с ID для unit-тестов сервисов; сохранение в БД не требуется. */
public final class BusinessTestFixtures {

    public static final Instant NOW = Instant.parse("2026-11-08T12:00:00Z");

    private BusinessTestFixtures() {}

    public static MenuItemEntity menuItem(long id, long placeId) {
        var item =
                new MenuItemEntity(placeId, "Шаурма", "Описание", new BigDecimal("250.00"), MenuCategory.SHAWARMA, 4);
        ReflectionTestUtils.setField(item, "id", id);
        return item;
    }

    public static ModifierEntity modifier(long id, long itemId) {
        var modifier = new ModifierEntity(itemId, "Соус", new BigDecimal("0.10"), ModifierType.ADDON, true);
        ReflectionTestUtils.setField(modifier, "id", id);
        return modifier;
    }

    public static OrderRow order(long id, long placeId, OrderStatus status) {
        return order(id, placeId, status, null, null);
    }

    public static OrderRow order(long id, long placeId, OrderStatus status, CancellationReason reason, String comment) {
        return new OrderRow(
                id,
                placeId,
                NOW.minusSeconds(60),
                status == OrderStatus.COOKING ? NOW : null,
                status == OrderStatus.READY ? NOW : null,
                status == OrderStatus.COMPLETED ? NOW : null,
                status == OrderStatus.CANCELLED ? NOW : null,
                reason,
                comment,
                status,
                OrderType.PICKUP,
                "Имя из заказа",
                new BigDecimal("500.20"));
    }

    public static OrderItemRow orderItem(long orderId) {
        return new OrderItemRow(
                orderId,
                new OrderItemSnapshot(
                        null,
                        "Снимок заказа " + orderId,
                        new BigDecimal("250.00"),
                        2,
                        new BigDecimal("500.20"),
                        List.of(new ModifierSnapshot(ModifierType.ADDON, "Соус", new BigDecimal("0.10")))));
    }
}
