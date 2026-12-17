package shawarma.customer.order.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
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
import shawarma.customer.order.domain.OrderLimits;
import shawarma.customer.order.persistence.OrderCreationPlaceRepository;
import shawarma.customer.order.persistence.OrderCreationPlaceRepository.PlaceRow;
import shawarma.customer.order.persistence.OrderCreationRepository;
import shawarma.customer.order.persistence.OrderCreationRequestRepository;
import shawarma.customer.promo.domain.PromoOffer;
import shawarma.customer.promo.persistence.CheckoutPromoRepository;
import shawarma.shared.order.ModifierSnapshot;
import shawarma.shared.order.OrderItemSnapshot;
import shawarma.shared.promo.PromoCode;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_CUSTOMER')")
public class OrderCreationService {

    private static final ZoneId UFA_ZONE = ZoneId.of("Asia/Yekaterinburg");
    private static final DateTimeFormatter RESTRICTION_TIME =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss").withZone(UFA_ZONE);
    private static final String ACTIVE_ORDER_PERIOD =
            "за последние " + OrderLimits.ACTIVE_ORDER_WINDOW.toHours() + " часа";

    private static final BigDecimal MAX_ORDER_AMOUNT = new BigDecimal("99999999.99");
    private static final BigDecimal NO_DISCOUNT = new BigDecimal("0.00");

    private final OrderCreationRepository orderRepository;
    private final OrderCreationRequestRepository requests;
    private final CartRepository cartRepository;
    private final CartCatalogService cartCatalogService;
    private final CustomerAccessService customerAccessService;
    private final OrderCreationPlaceRepository placeRepository;
    private final CheckoutPromoRepository promoRepository;
    private final Clock clock;
    private final BusinessMetrics metrics;

    private final PriceCalculator priceCalculator = new PriceCalculator();

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long createOrder(Long userId, String customerName, PromoCode promoCode, UUID key) {
        try {
            return createOrderInternal(userId, customerName, promoCode, key);
        } catch (ApiException exception) {
            metrics.recordOrderRejected(exception.getCode());
            throw exception;
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PromoPrice previewPromo(long userId, PromoCode code) {
        var cart = priceCart(userId, false);
        var promo = promoRepository.findForCustomer(code, userId, false).orElse(null);
        Instant now = clock.instant();
        checkPlaceHours(cart.place(), now);
        return applyPromo(cart, userId, promo, now);
    }

    private Long createOrderInternal(Long userId, String customerName, PromoCode promoCode, UUID key) {

        if (userId == null
                || customerName == null
                || customerName.isBlank()
                || customerName.codePointCount(0, customerName.length()) > 100) {

            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректные данные клиента");
        }

        customerAccessService.lockCustomer(userId);

        String requestHash = key == null ? null : requestHash(promoCode);
        if (key != null) {
            var previous = requests.find(userId, key).orElse(null);
            if (previous != null) {
                if (!previous.requestHash().equals(requestHash)) {
                    throw new ApiException(
                            ErrorCode.ORDER_IDEMPOTENCY_CONFLICT, "Ключ уже использован для другого запроса");
                }
                return previous.orderId();
            }
        }

        var cart = priceCart(userId, true);
        PromoOffer promo = null;
        if (promoCode != null) {
            // Если точка закрыта, не ждём промокод.
            checkPlaceHours(cart.place(), clock.instant());
            promo = promoRepository.findForCustomer(promoCode, userId, true).orElse(null);
        }
        Instant now = clock.instant();
        checkPlaceHours(cart.place(), now);
        checkOrderLimits(userId, cart, now);
        PromoPrice price = promoCode == null
                ? new PromoPrice(cart.subtotal(), NO_DISCOUNT, cart.subtotal())
                : applyPromo(cart, userId, promo, now);
        if (promo != null) {
            promoRepository.incrementUses(promo.id());
        }

        long orderId = orderRepository.insert(
                userId,
                customerName,
                cart.placeId(),
                price.totalAmount(),
                price.discountAmount(),
                promo == null ? null : promo.id(),
                now,
                cart.items());

        if (key != null) {
            requests.insert(userId, key, requestHash, orderId);
        }
        cartRepository.deleteCart(userId);
        metrics.recordOrderCreated(cart.placeId(), price.totalAmount());
        return orderId;
    }

    private void checkOrderLimits(long userId, PricedCart cart, Instant now) {
        var limits = orderRepository.loadLimits(userId, now.minus(OrderLimits.ACTIVE_ORDER_WINDOW));
        long quantity =
                cart.items().stream().mapToLong(OrderItemSnapshot::quantity).sum();
        var violation = limits.check(quantity, cart.subtotal(), now);
        if (violation.isEmpty()) {
            return;
        }
        throw switch (violation.get()) {
            case NO_SHOW ->
                new ApiException(
                        ErrorCode.ORDER_TEMPORARILY_RESTRICTED,
                        "Из-за двух неявок оформление ограничено до "
                                + formatRestrictionTime(
                                        limits.restrictedUntil(now).orElseThrow())
                                + " по времени Уфы.");
            case ACTIVE_ORDERS ->
                new ApiException(
                        ErrorCode.ACTIVE_ORDER_LIMIT_EXCEEDED,
                        "Достигнут лимит активных заказов " + ACTIVE_ORDER_PERIOD + " (" + limits.maxOrders()
                                + "). Проверьте раздел «Ваши заказы».");
            case COOLDOWN ->
                new ApiException(
                        ErrorCode.ORDER_COOLDOWN_ACTIVE,
                        "Следующий заказ можно оформить через " + limits.secondsUntilNextOrder(now) + " сек.");
            case QUANTITY ->
                new ApiException(
                        ErrorCode.ORDER_QUANTITY_LIMIT_EXCEEDED,
                        "Лимит на активные заказы " + ACTIVE_ORDER_PERIOD + " — " + OrderLimits.MAX_QUANTITY
                                + " шт. В этом заказе доступно " + limits.availableQuantity() + " шт.");
            case AMOUNT ->
                new ApiException(
                        ErrorCode.ORDER_VALUE_LIMIT_EXCEEDED,
                        "Лимит на активные заказы " + ACTIVE_ORDER_PERIOD + " до скидок — "
                                + limits.maxAmount().toPlainString() + " ₽. В этом заказе доступно "
                                + limits.availableAmount().toPlainString() + " ₽.");
        };
    }

    private static String formatRestrictionTime(Instant until) {
        return RESTRICTION_TIME.format(until.getNano() == 0 ? until : until.plusSeconds(1));
    }

    private static String requestHash(PromoCode promoCode) {
        String command = "PICKUP:" + (promoCode == null ? "" : promoCode.value());
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(command.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 недоступен", exception);
        }
    }

    private PricedCart priceCart(long userId, boolean lock) {
        var cart = cartRepository
                .findCart(userId, lock)
                .orElseThrow(() -> new ApiException(ErrorCode.CART_EMPTY, "Корзина пуста"));

        var cartItems = cartRepository.findItems(cart.id());

        if (cartItems.isEmpty()) {
            throw new ApiException(ErrorCode.CART_EMPTY, "Корзина пуста");
        }

        var place = placeRepository
                .find(cart.placeId(), lock)
                .orElseThrow(() -> new ApiException(ErrorCode.PLACE_NOT_ACCEPTING_ORDERS, "Точка питания недоступна"));
        if (!"OPEN".equals(place.status())) {
            throw new ApiException(ErrorCode.PLACE_NOT_ACCEPTING_ORDERS, "Точка не принимает заказы");
        }

        var catalog = cartCatalogService.load(cart.placeId(), lock);

        List<OrderItemSnapshot> snapshots = new ArrayList<>();
        BigDecimal totalAmount = BigDecimal.ZERO;

        for (var cartItem : cartItems) {

            var dish = catalog.dishes().get(cartItem.menuItemId());

            if (dish == null || !dish.available() || dish.archived()) {

                throw new ApiException(ErrorCode.ITEM_UNAVAILABLE, "Блюдо недоступно");
            }

            if (cartItem.quantity() <= 0) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректное количество блюда");
            }

            List<ModifierSnapshot> modifierSnapshots = new ArrayList<>();

            List<BigDecimal> modifierPrices = new ArrayList<>();

            Set<Long> selectedIds = new HashSet<>();

            for (var selected : cartItem.modifiers()) {

                if (!selectedIds.add(selected.modifierId())) {
                    throw new ApiException(ErrorCode.VALIDATION_ERROR, "Модификаторы повторяются");
                }

                var modifier = catalog.modifiers().get(selected.modifierId());

                if (modifier == null || !modifier.available() || modifier.menuItemId() != cartItem.menuItemId()) {

                    throw new ApiException(ErrorCode.ITEM_UNAVAILABLE, "Модификатор недоступен");
                }

                modifierSnapshots.add(new ModifierSnapshot(modifier.type(), modifier.name(), modifier.price()));

                modifierPrices.add(modifier.price());
            }

            BigDecimal subtotal = priceCalculator.subtotal(dish.price(), modifierPrices, cartItem.quantity());

            if (priceCalculator.exceedsLimit(subtotal)) {
                throw new ApiException(
                        ErrorCode.ORDER_AMOUNT_LIMIT_EXCEEDED,
                        "Сумма позиции "
                                + subtotal.toPlainString()
                                + " превышает допустимый лимит "
                                + MAX_ORDER_AMOUNT.toPlainString());
            }

            totalAmount = totalAmount.add(subtotal);

            if (priceCalculator.exceedsLimit(totalAmount)) {
                throw new ApiException(
                        ErrorCode.ORDER_AMOUNT_LIMIT_EXCEEDED,
                        "Сумма заказа "
                                + totalAmount.toPlainString()
                                + " превышает допустимый лимит "
                                + MAX_ORDER_AMOUNT.toPlainString());
            }

            snapshots.add(new OrderItemSnapshot(
                    dish.id(), dish.name(), dish.price(), cartItem.quantity(), subtotal, modifierSnapshots));
        }

        if (totalAmount.signum() <= 0) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Стоимость заказа должна быть положительной");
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
        LocalTime lastOrderTime = place.closingTime().minusMinutes(15);

        if (localTime.isBefore(place.openingTime()) || localTime.isAfter(lastOrderTime)) {

            throw new ApiException(ErrorCode.PLACE_NOT_ACCEPTING_ORDERS, "Приём заказов сейчас недоступен");
        }
    }

    private record PricedCart(long placeId, PlaceRow place, List<OrderItemSnapshot> items, BigDecimal subtotal) {}

    public record PromoPrice(BigDecimal subtotalAmount, BigDecimal discountAmount, BigDecimal totalAmount) {}
}
