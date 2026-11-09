package shawarma.customer.cart.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import shawarma.shared.menu.ModifierType;

public record CartView(
        Long cartId,
        Long placeId,
        List<Item> items,
        BigDecimal totalAmount,
        Instant updatedAt) {

    public static CartView empty() {
        return new CartView(
                null,
                null,
                List.of(),
                new BigDecimal("0.00"),
                null);
    }

    public record Item(
            long itemId,
            long menuItemId,
            String dishName,
            int quantity,
            List<Modifier> selectedModifiers,
            boolean available,
            BigDecimal subtotal) {
    }

    public record Modifier(
            long modifierId,
            ModifierType type,
            String name,
            BigDecimal price,
            boolean available) {
    }
}