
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.metrics.BusinessMetrics;
import shawarma.customer.auth.application.CustomerAccessService;
import shawarma.customer.cart.domain.PriceCalculator;
import shawarma.customer.cart.persistence.CartRepository;
import shawarma.customer.catalog.application.CartCatalogService;
import shawarma.customer.order.persistence.OrderCreationEntity;
import shawarma.customer.order.persistence.OrderCreationRepository;
import shawarma.customer.order.persistence.OrderCreationItemEntity;
import shawarma.customer.order.persistence.OrderCreationItemRepository;
import shawarma.customer.order.persistence.OrderCreationPlaceRepository;
import shawarma.customer.order.persistence.OrderCreationPlaceRepository.PlaceRow;
import shawarma.customer.promo.domain.PromoOffer;
import shawarma.customer.promo.persistence.CheckoutPromoRepository;
import shawarma.shared.order.ModifierSnapshot;
import shawarma.shared.order.OrderItemSnapshot;
import shawarma.shared.promo.PromoCode;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_CUSTOMER')")
public class OrderCreationService {

    private static final ZoneId UFA_ZONE =
            ZoneId.of("Asia/Yekaterinburg");

    private static final BigDecimal MAX_ORDER_AMOUNT =
            new BigDecimal("99999999.99");
    private static final BigDecimal NO_DISCOUNT = new BigDecimal("0.00");

    private final OrderCreationRepository orderRepository;
    private final OrderCreationItemRepository itemRepository;
    private final CartRepository cartRepository;
    private final CartCatalogService cartCatalogService;
    private final CustomerAccessService customerAccessService;
    private final OrderCreationPlaceRepository placeRepository;
    private final CheckoutPromoRepository promoRepository;
    private final Clock clock;
    private final BusinessMetrics metrics;

    private final PriceCalculator priceCalculator =
            new PriceCalculator();

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long createOrder(Long userId, String customerName, PromoCode promoCode) {
        try {
            return createOrderInternal(userId, customerName, promoCode);
        } catch (ApiException exception) {
            metrics.recordOrderRejected(exception.getCode());
            throw exception;
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PromoPrice previewPromo(long userId, PromoCode code) {
        var cart = priceCart(userId, false);
        var promo = promoRepository.find(code, false).orElse(null);
        Instant now = clock.instant();
        checkPlaceHours(cart.place(), now);
        return applyPromo(cart, userId, promo, now);
    }

    private Long createOrderInternal(Long userId, String customerName, PromoCode promoCode) {

        if (userId == null ||
                customerName == null ||
                customerName.isBlank() ||
                customerName.length() > 100) {

            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "Некорректные данные клиента"
            );
        }

        customerAccessService.lockCustomer(userId);

        var cart = priceCart(userId, true);
        PromoOffer promo = null;
        if (promoCode != null) {
            // Если точка закрыта, не ждём промокод.
            checkPlaceHours(cart.place(), clock.instant());
            promo = promoRepository.find(promoCode, true).orElse(null);
        }
        Instant now = clock.instant();
        checkPlaceHours(cart.place(), now);
        PromoPrice price = promoCode == null
                ? new PromoPrice(cart.subtotal(), NO_DISCOUNT, cart.subtotal())
                : applyPromo(cart, userId, promo, now);
        if (promo != null) {
            promoRepository.incrementUses(promo.id());
        }

        var order = orderRepository.save(new OrderCreationEntity(userId, customerName, cart.placeId(),
                price.totalAmount(), price.discountAmount(), promo == null ? null : promo.id(), now));

        for (OrderItemSnapshot item : cart.items()) {
            itemRepository.save(new OrderCreationItemEntity(order.getId(), item.menuItemId(), item.dishName(),
                    item.basePrice(), item.quantity(), item.subtotal(), item.modifiersSnapshot()));
        }

        cartRepository.deleteCart(userId);
        metrics.recordOrderCreated(cart.placeId(), price.totalAmount());
        return order.getId();
    }

    private PricedCart priceCart(long userId, boolean lock) {
        var cart = cartRepository.findCart(userId, lock)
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

        var place = placeRepository.find(cart.placeId(), lock)
                .orElseThrow(() -> new ApiException(ErrorCode.PLACE_NOT_ACCEPTING_ORDERS, "Точка питания недоступна"));
        if (!"OPEN".equals(place.status())) {
            throw new ApiException(ErrorCode.PLACE_NOT_ACCEPTING_ORDERS, "Точка не принимает заказы");
        }

        var catalog = cartCatalogService.load(
                cart.placeId(), lock
        );

        List<OrderItemSnapshot> snapshots = new ArrayList<>();
        BigDecimal totalAmount = BigDecimal.ZERO;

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

        return new PricedCart(cart.placeId(), place, snapshots, totalAmount);
    }

    private static PromoPrice applyPromo(PricedCart cart, long userId, PromoOffer promo, Instant now) {
        if (promo == null || !promo.appliesTo(userId, cart.placeId(), now)) {
            throw promoNotApplicable();
        }
        BigDecimal discount = promo.discountOn(cart.subtotal());
        if (discount.signum() <= 0) {
            throw promoNotApplicable();
        }
        return new PromoPrice(cart.subtotal(), discount, cart.subtotal().subtract(discount));
    }

    private static ApiException promoNotApplicable() {
        return new ApiException(ErrorCode.PROMO_CODE_NOT_APPLICABLE, "Промокод нельзя применить к этому заказу");
    }

    private static void checkPlaceHours(PlaceRow place, Instant now) {
        LocalTime localTime = LocalTime.ofInstant(now, UFA_ZONE);
        LocalTime lastOrderTime =
                place.closingTime().minusMinutes(15);

        if (localTime.isBefore(place.openingTime()) ||
                localTime.isAfter(lastOrderTime)) {

            throw new ApiException(
                    ErrorCode.PLACE_NOT_ACCEPTING_ORDERS,
                    "Приём заказов сейчас недоступен"
            );
        }
    }

    private record PricedCart(long placeId, PlaceRow place, List<OrderItemSnapshot> items, BigDecimal subtotal) {}

    public record PromoPrice(BigDecimal subtotalAmount, BigDecimal discountAmount, BigDecimal totalAmount) {}
}
