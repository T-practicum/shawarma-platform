package shawarma.support;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;
import shawarma.business.kitchen.persistence.KitchenOrderEntity;
import shawarma.business.kitchen.persistence.KitchenOrderItemEntity;
import shawarma.business.menu.persistence.MenuItemEntity;
import shawarma.business.menu.persistence.ModifierEntity;
import shawarma.shared.menu.MenuCategory;
import shawarma.shared.menu.ModifierType;
import shawarma.shared.order.ModifierSnapshot;
import shawarma.shared.order.OrderStatus;
import shawarma.shared.order.OrderType;

/** Объекты с ID для unit-тестов сервисов; сохранение в БД не требуется. */
public final class BusinessTestFixtures {

	public static final Instant NOW = Instant.parse("2026-11-08T12:00:00Z");

	private BusinessTestFixtures() {
	}

	public static MenuItemEntity menuItem(long id, long placeId) {
		var item = new MenuItemEntity(placeId, "Шаурма", "Описание", new BigDecimal("250.00"), MenuCategory.SHAWARMA, 4);
		ReflectionTestUtils.setField(item, "id", id);
		return item;
	}

	public static ModifierEntity modifier(long id, long itemId) {
		var modifier = new ModifierEntity(itemId, "Соус", new BigDecimal("0.10"), ModifierType.ADDON, true);
		ReflectionTestUtils.setField(modifier, "id", id);
		return modifier;
	}

	public static KitchenOrderEntity order(long id, long placeId, OrderStatus status) {
		var order = BeanUtils.instantiateClass(KitchenOrderEntity.class);
		ReflectionTestUtils.setField(order, "id", id);
		ReflectionTestUtils.setField(order, "placeId", placeId);
		ReflectionTestUtils.setField(order, "customerName", "Имя из заказа");
		ReflectionTestUtils.setField(order, "totalAmount", new BigDecimal("500.20"));
		ReflectionTestUtils.setField(order, "status", status);
		ReflectionTestUtils.setField(order, "orderType", OrderType.PICKUP);
		ReflectionTestUtils.setField(order, "createdAt", NOW.minusSeconds(60));
		return order;
	}

	public static KitchenOrderItemEntity orderItem(long orderId) {
		var item = BeanUtils.instantiateClass(KitchenOrderItemEntity.class);
		ReflectionTestUtils.setField(item, "orderId", orderId);
		ReflectionTestUtils.setField(item, "dishName", "Снимок заказа " + orderId);
		ReflectionTestUtils.setField(item, "basePrice", new BigDecimal("250.00"));
		ReflectionTestUtils.setField(item, "quantity", 2);
		ReflectionTestUtils.setField(item, "subtotal", new BigDecimal("500.20"));
		ReflectionTestUtils.setField(item, "modifiersSnapshot",
				List.of(new ModifierSnapshot(ModifierType.ADDON, "Соус", new BigDecimal("0.10"))));
		return item;
	}
}
