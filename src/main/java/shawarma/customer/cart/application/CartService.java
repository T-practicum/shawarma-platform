package shawarma.customer.cart.application;

import java.math.BigDecimal;
import java.time.Clock;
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
import shawarma.customer.auth.application.CustomerAccessService;
import shawarma.customer.cart.domain.PriceCalculator;
import shawarma.customer.cart.persistence.CartRepository;
import shawarma.customer.catalog.application.CartCatalogService;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_CUSTOMER')")
public class CartService {

    private final CartRepository carts;
    private final CustomerAccessService customers;
    private final CartCatalogService catalog;
    private final Clock clock;

    private final PriceCalculator prices = new PriceCalculator();

    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ)
    public CartView get(long userId) {
        var cart = carts.findCart(userId, false).orElse(null);

        if (cart == null) {
            return CartView.empty();
        }

        var snapshot = catalog.load(cart.placeId(), false);

        return buildView(cart, carts.findItems(cart.id()), snapshot);
    }

    @Transactional
    public AddResult add(
            long userId,
            long menuItemId,
            int quantity,
            List<Long> modifierIds) {

        validateQuantity(quantity);

        Set<Long> selectedIds = new HashSet<>(modifierIds);

        if (selectedIds.size() != modifierIds.size()) {
            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "Модификаторы не должны повторяться");
        }

        customers.lockCustomer(userId);

        var cart = carts.findCart(userId, true).orElse(null);
        long placeId = catalog.findPlaceId(menuItemId);

        if (cart != null && cart.placeId() != placeId) {
            throw new ApiException(
                    ErrorCode.CART_PLACE_CONFLICT,
                    "Сначала очистите корзину другой точки");
        }

        var snapshot = catalog.load(placeId, true);
        var dish = snapshot.dishes().get(menuItemId);

        if (dish == null || !dish.available() || dish.archived()) {
            throw unavailable();
        }

        List<CartRepository.SavedModifier> savedModifiers =
                new ArrayList<>();

        for (long modifierId : selectedIds.stream().sorted().toList()) {
            var modifier = snapshot.modifiers().get(modifierId);

            if (modifier == null
                    || modifier.menuItemId() != menuItemId
                    || !modifier.available()) {
                throw unavailable();
            }

            savedModifiers.add(new CartRepository.SavedModifier(
                    modifier.id(),
                    modifier.type(),
                    modifier.name(),
                    modifier.price()));
        }

        List<CartRepository.ItemRow> existingItems =
                cart == null ? List.of() : carts.findItems(cart.id());

        CartRepository.ItemRow matching = null;

        for (var item : existingItems) {
            if (item.menuItemId() == menuItemId
                    && modifierIdsOf(item).equals(selectedIds)) {
                matching = item;
                break;
            }
        }

        long newQuantity = quantity;

        if (matching != null) {
            newQuantity += matching.quantity();
        }

        if (newQuantity > Integer.MAX_VALUE) {
            throw new ApiException(
                    ErrorCode.CART_QUANTITY_LIMIT_EXCEEDED,
                    "Превышено допустимое количество");
        }

        var now = clock.instant();

        long cartId = cart == null
                ? carts.createCart(userId, placeId, now)
                : cart.id();

        boolean created = matching == null;

        if (created) {
            carts.addItem(
                    cartId,
                    menuItemId,
                    quantity,
                    savedModifiers);
        } else {
            carts.updateQuantity(
                    cartId,
                    matching.id(),
                    (int) newQuantity);
        }

        carts.touch(cartId, now);

        CartView result = readAfterChange(userId, snapshot);
        checkAmount(result);

        return new AddResult(result, created);
    }

    @Transactional
    public CartView update(long userId, long itemId, int quantity) {
        validateQuantity(quantity);
        customers.lockCustomer(userId);

        var cart = requireCart(userId);
        var items = carts.findItems(cart.id());

        requireItem(items, itemId);

        var snapshot = catalog.load(cart.placeId(), true);
        var now = clock.instant();

        carts.updateQuantity(cart.id(), itemId, quantity);
        carts.touch(cart.id(), now);

        CartView result = readAfterChange(userId, snapshot);
        checkAmount(result);

        return result;
    }

    @Transactional
    public CartView delete(long userId, long itemId) {
        customers.lockCustomer(userId);

        var cart = requireCart(userId);
        var items = carts.findItems(cart.id());

        requireItem(items, itemId);

        var snapshot = catalog.load(cart.placeId(), true);
        var now = clock.instant();

        carts.deleteItem(cart.id(), itemId);

        if (carts.findItems(cart.id()).isEmpty()) {
            carts.deleteCart(userId);
            return CartView.empty();
        }

        carts.touch(cart.id(), now);

        return readAfterChange(userId, snapshot);
    }

    @Transactional
    public void clear(long userId) {
        customers.lockCustomer(userId);
        carts.deleteCart(userId);
    }

    private CartRepository.CartRow requireCart(long userId) {
        return carts.findCart(userId, true)
                .orElseThrow(() -> notFound());
    }

    private void requireItem(
            List<CartRepository.ItemRow> items,
            long itemId) {

        for (var item : items) {
            if (item.id() == itemId) {
                return;
            }
        }

        throw notFound();
    }

    private Set<Long> modifierIdsOf(CartRepository.ItemRow item) {
        Set<Long> ids = new HashSet<>();

        for (var modifier : item.modifiers()) {
            ids.add(modifier.modifierId());
        }

        return ids;
    }

    private CartView readAfterChange(
            long userId,
            CartCatalogService.Snapshot snapshot) {

        var cart = carts.findCart(userId, false).orElseThrow();

        return buildView(
                cart,
                carts.findItems(cart.id()),
                snapshot);
    }

    private CartView buildView(
            CartRepository.CartRow cart,
            List<CartRepository.ItemRow> items,
            CartCatalogService.Snapshot snapshot) {

        List<CartView.Item> result = new ArrayList<>();
        BigDecimal total = new BigDecimal("0.00");
        boolean allAvailable = true;

        for (var item : items) {
            var dish = snapshot.dishes().get(item.menuItemId());

            boolean available = dish != null
                    && dish.available()
                    && !dish.archived();

            List<CartView.Modifier> modifiers = new ArrayList<>();
            List<BigDecimal> modifierPrices = new ArrayList<>();

            for (var saved : item.modifiers()) {
                var current = snapshot.modifiers().get(saved.modifierId());

                boolean modifierAvailable = current != null
                        && current.menuItemId() == item.menuItemId()
                        && current.available();

                available = available && modifierAvailable;

                if (current == null) {
                    modifiers.add(new CartView.Modifier(
                            saved.modifierId(),
                            saved.type(),
                            saved.name(),
                            saved.price(),
                            false));
                } else {
                    modifiers.add(new CartView.Modifier(
                            current.id(),
                            current.type(),
                            current.name(),
                            current.price(),
                            modifierAvailable));

                    modifierPrices.add(current.price());
                }
            }

            BigDecimal subtotal = null;

            if (available) {
                subtotal = prices.subtotal(
                        dish.price(),
                        modifierPrices,
                        item.quantity());

                total = total.add(subtotal);
            } else {
                allAvailable = false;
            }

            result.add(new CartView.Item(
                    item.id(),
                    item.menuItemId(),
                    dish == null ? "Блюдо недоступно" : dish.name(),
                    item.quantity(),
                    List.copyOf(modifiers),
                    available,
                    subtotal));
        }

        return new CartView(
                cart.id(),
                cart.placeId(),
                List.copyOf(result),
                allAvailable ? total : null,
                cart.updatedAt());
    }

    private void validateQuantity(int quantity) {
        if (quantity < 1) {
            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "Количество должно быть не меньше 1");
        }
    }

    private void checkAmount(CartView cart) {
        if (prices.exceedsLimit(cart.totalAmount())) {
            throw new ApiException(
                    ErrorCode.ORDER_AMOUNT_LIMIT_EXCEEDED,
                    "Превышена допустимая сумма");
        }
    }

    private ApiException unavailable() {
        return new ApiException(
                ErrorCode.ITEM_UNAVAILABLE,
                "Блюдо или выбранный модификатор недоступны");
    }

    private ApiException notFound() {
        return new ApiException(
                ErrorCode.RESOURCE_NOT_FOUND,
                "Позиция корзины не найдена");
    }

    public record AddResult(CartView cart, boolean created) {
    }
}