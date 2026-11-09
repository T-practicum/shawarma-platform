package shawarma.customer.cart.api.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import shawarma.customer.cart.application.CartView;
import shawarma.shared.menu.ModifierType;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CartResponse(
        @JsonProperty("cart_id") Long cartId,
        @JsonProperty("place_id") Long placeId,
        List<Item> items,
        @JsonProperty("total_amount") BigDecimal totalAmount,
        @JsonProperty("updated_at") Instant updatedAt) {

    public static CartResponse from(CartView cart) {
        List<Item> items = new ArrayList<>();

        for (var item : cart.items()) {
            List<Modifier> modifiers = new ArrayList<>();

            for (var modifier : item.selectedModifiers()) {
                modifiers.add(new Modifier(
                        modifier.modifierId(),
                        modifier.type(),
                        modifier.name(),
                        modifier.price(),
                        modifier.available()));
            }

            items.add(new Item(
                    item.itemId(),
                    item.menuItemId(),
                    item.dishName(),
                    item.quantity(),
                    List.copyOf(modifiers),
                    item.available(),
                    item.subtotal()));
        }

        return new CartResponse(
                cart.cartId(),
                cart.placeId(),
                List.copyOf(items),
                cart.totalAmount(),
                cart.updatedAt());
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Item(
            @JsonProperty("item_id") long itemId,
            @JsonProperty("menu_item_id") long menuItemId,
            @JsonProperty("dish_name") String dishName,
            int quantity,
            @JsonProperty("selected_modifiers") List<Modifier> modifiers,
            @JsonProperty("is_available") boolean available,
            BigDecimal subtotal) {
    }

    public record Modifier(
            @JsonProperty("modifier_id") long modifierId,
            ModifierType type,
            String name,
            BigDecimal price,
            @JsonProperty("is_available") boolean available) {
    }
}