package shawarma.customer.catalog.application;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.customer.catalog.persistence.CartCatalogRepository;
import shawarma.shared.menu.ModifierType;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class CartCatalogService {

    private final CartCatalogRepository catalog;

    public long findPlaceId(long menuItemId) {
        return catalog.findPlaceId(menuItemId)
                .orElseThrow(() -> new ApiException(
                        ErrorCode.ITEM_UNAVAILABLE,
                        "Блюдо недоступно"));
    }

    public Snapshot load(long placeId, boolean lock) {
        Map<Long, Dish> dishes = new HashMap<>();

        for (var row : catalog.findDishes(placeId, lock)) {
            dishes.put(row.id(), new Dish(
                    row.id(),
                    row.name(),
                    row.price(),
                    row.available(),
                    row.archived()));
        }

        Map<Long, Modifier> modifiers = new HashMap<>();

        for (var row : catalog.findModifiers(placeId, lock)) {
            modifiers.put(row.id(), new Modifier(
                    row.id(),
                    row.menuItemId(),
                    row.name(),
                    row.price(),
                    row.type(),
                    row.available()));
        }

        return new Snapshot(
                placeId,
                Map.copyOf(dishes),
                Map.copyOf(modifiers));
    }

    public record Snapshot(
            long placeId,
            Map<Long, Dish> dishes,
            Map<Long, Modifier> modifiers) {
    }

    public record Dish(
            long id,
            String name,
            BigDecimal price,
            boolean available,
            boolean archived) {
    }

    public record Modifier(
            long id,
            long menuItemId,
            String name,
            BigDecimal price,
            ModifierType type,
            boolean available) {
    }
}