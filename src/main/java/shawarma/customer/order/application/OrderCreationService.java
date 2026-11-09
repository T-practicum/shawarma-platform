
package shawarma.customer.order.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.customer.auth.application.CustomerAccessService;
import shawarma.customer.cart.domain.PriceCalculator;
import shawarma.customer.cart.persistence.CartRepository;
import shawarma.customer.catalog.application.CartCatalogService;
import shawarma.customer.order.persistence.OrderCreationEntity;
import shawarma.customer.order.persistence.OrderCreationRepository;
import shawarma.customer.order.persistence.OrderCreationItemEntity;
import shawarma.customer.order.persistence.OrderCreationItemRepository;
import shawarma.shared.order.ModifierSnapshot;
import shawarma.shared.order.OrderItemSnapshot;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_CUSTOMER')")
public class OrderCreationService {

    private static final ZoneId UFA_ZONE =
            ZoneId.of("Asia/Yekaterinburg");

    private static final BigDecimal MAX_ORDER_AMOUNT =
            new BigDecimal("99999999.99");

    private final OrderCreationRepository orderRepository;
    private final OrderCreationItemRepository itemRepository;
    private final CartRepository cartRepository;
    private final CartCatalogService cartCatalogService;
    private final CustomerAccessService customerAccessService;
    private final JdbcClient jdbc;
    private final Clock clock;

    private final PriceCalculator priceCalculator =
            new PriceCalculator();

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long createOrder(Long userId, String customerName) {

        // 1. Проверка обязательных данных
        if (userId == null ||
                customerName == null ||
                customerName.isBlank() ||
                customerName.length() > 100) {

            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "Некорректные данные клиента"
            );
        }

        // 2. Блокировка клиента
        customerAccessService.lockCustomer(userId);

        // 3. Получение и блокировка корзины
        var cart = cartRepository.findCart(userId, true)
                .orElseThrow(() -> new ApiException(
                        ErrorCode.CART_EMPTY,
                        "Корзина пуста"
                ));

        var cartItems = cartRepository.findItems(cart.id());

        if (cartItems.isEmpty()) {
            throw new ApiException(
                    ErrorCode.CART_EMPTY,
                    "Корзина пуста"
            );
        }

        // 4. Проверка точки питания
        checkPlace(cart.placeId());

        // 5. Загрузка актуального каталога с блокировкой
        var catalog = cartCatalogService.load(
                cart.placeId(), true
        );

        List<OrderItemSnapshot> snapshots = new ArrayList<>();
        BigDecimal totalAmount = BigDecimal.ZERO;

        // 6. Проверка блюд и модификаторов
        for (var cartItem : cartItems) {

            var dish = catalog.dishes().get(
                    cartItem.menuItemId()
            );

            if (dish == null ||
                    !dish.available() ||
                    dish.archived()) {

                throw new ApiException(
                        ErrorCode.ITEM_UNAVAILABLE,
                        "Блюдо недоступно"
                );
            }

            if (cartItem.quantity() <= 0) {
                throw new ApiException(
                        ErrorCode.VALIDATION_ERROR,
                        "Некорректное количество блюда"
                );
            }

            List<ModifierSnapshot> modifierSnapshots =
                    new ArrayList<>();

            List<BigDecimal> modifierPrices =
                    new ArrayList<>();

            Set<Long> selectedIds = new HashSet<>();

            for (var selected : cartItem.modifiers()) {

                if (!selectedIds.add(selected.modifierId())) {
                    throw new ApiException(
                            ErrorCode.VALIDATION_ERROR,
                            "Модификаторы повторяются"
                    );
                }

                var modifier = catalog.modifiers().get(
                        selected.modifierId()
                );

                if (modifier == null ||
                        !modifier.available() ||
                        modifier.menuItemId()
                                != cartItem.menuItemId()) {

                    throw new ApiException(
                            ErrorCode.ITEM_UNAVAILABLE,
                            "Модификатор недоступен"
                    );
                }

                modifierSnapshots.add(
                        new ModifierSnapshot(
                                modifier.type(),
                                modifier.name(),
                                modifier.price()
                        )
                );

                modifierPrices.add(modifier.price());
            }

            // 7. Пересчёт стоимости по текущим ценам
            BigDecimal subtotal = priceCalculator.subtotal(
                    dish.price(),
                    modifierPrices,
                    cartItem.quantity()
            );

            if (priceCalculator.exceedsLimit(subtotal)) {
                throw new ApiException(
                        ErrorCode.ORDER_AMOUNT_LIMIT_EXCEEDED,
                        "Сумма позиции "
                                + subtotal.toPlainString()
                                + " превышает допустимый лимит "
                                + MAX_ORDER_AMOUNT.toPlainString()
                );
            }

            totalAmount = totalAmount.add(subtotal);

            if (priceCalculator.exceedsLimit(totalAmount)) {
                throw new ApiException(
                        ErrorCode.ORDER_AMOUNT_LIMIT_EXCEEDED,
                        "Сумма заказа "
                                + totalAmount.toPlainString()
                                + " превышает допустимый лимит "
                                + MAX_ORDER_AMOUNT.toPlainString()
                );
            }

            // 8. Фиксация состава и цен заказа
            snapshots.add(
                    new OrderItemSnapshot(
                            dish.id(),
                            dish.name(),
                            dish.price(),
                            cartItem.quantity(),
                            subtotal,
                            modifierSnapshots
                    )
            );
        }

        if (totalAmount.signum() <= 0) {
            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "Стоимость заказа должна быть положительной"
            );
        }

        // 9. Получение единого времени создания заказа
        Instant now = clock.instant();

        // 10. Создание заказа
        OrderCreationEntity order =
                new OrderCreationEntity(
                        userId,
                        customerName,
                        cart.placeId(),
                        totalAmount,
                        now
                );

        order = orderRepository.save(order);

        // 11. Сохранение позиций и JSONB-снимков
        for (OrderItemSnapshot item : snapshots) {

            OrderCreationItemEntity orderItem =
                    new OrderCreationItemEntity(
                            order.getId(),
                            item.menuItemId(),
                            item.dishName(),
                            item.basePrice(),
                            item.quantity(),
                            item.subtotal(),
                            item.modifiersSnapshot()
                    );

            itemRepository.save(orderItem);
        }

        // 12. Очистка корзины
        cartRepository.deleteCart(userId);

        // 13. Возврат ID созданного заказа
        return order.getId();
    }

    private void checkPlace(long placeId) {

        var place = jdbc.sql("""
                SELECT status, opening_time, closing_time
                FROM places
                WHERE id = :placeId
                FOR SHARE
                """)
                .param("placeId", placeId)
                .query((rs, rowNum) -> new PlaceInfo(
                        rs.getString("status"),
                        rs.getObject(
                                "opening_time",
                                LocalTime.class
                        ),
                        rs.getObject(
                                "closing_time",
                                LocalTime.class
                        )
                ))
                .optional()
                .orElseThrow(() -> new ApiException(
                        ErrorCode.PLACE_NOT_ACCEPTING_ORDERS,
                        "Точка питания недоступна"
                ));

        // Проверка статуса точки
        if (!"OPEN".equals(place.status())) {
            throw new ApiException(
                    ErrorCode.PLACE_NOT_ACCEPTING_ORDERS,
                    "Точка не принимает заказы"
            );
        }

        // Проверка расписания по времени Уфы
        LocalTime now = LocalTime.now(clock.withZone(UFA_ZONE));

        LocalTime lastOrderTime =
                place.closingTime().minusMinutes(15);

        if (now.isBefore(place.openingTime()) ||
                now.isAfter(lastOrderTime)) {

            throw new ApiException(
                    ErrorCode.PLACE_NOT_ACCEPTING_ORDERS,
                    "Приём заказов сейчас недоступен"
            );
        }
    }

    private record PlaceInfo(
            String status,
            LocalTime openingTime,
            LocalTime closingTime
    ) {
    }
}
