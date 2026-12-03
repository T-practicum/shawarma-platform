package shawarma.customer.catalog.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.customer.catalog.persistence.CatalogRepository;

@Service
@RequiredArgsConstructor
public class CatalogService {

    private final CatalogRepository catalog;

    public void requirePlace(long placeId) {
        if (!catalog.placeExists(placeId)) {
            throw new ApiException(
                    ErrorCode.RESOURCE_NOT_FOUND,
                    "Точка не найдена");
        }
    }

    @Transactional(readOnly = true)
    public List<PublicMenuItemView> getMenu(long placeId) {
        requirePlace(placeId);

        var items = catalog.findMenuItems(placeId);
        var modifiers = catalog.findModifiers(placeId);

        Map<Long, List<PublicModifierView>> modifiersByItem =
                new HashMap<>();

        for (var modifier : modifiers) {
            var view = new PublicModifierView(
                    modifier.id(),
                    modifier.name(),
                    modifier.price(),
                    modifier.type(),
                    modifier.available());

            var itemModifiers =
                    modifiersByItem.get(modifier.menuItemId());

            if (itemModifiers == null) {
                itemModifiers = new ArrayList<>();
                modifiersByItem.put(modifier.menuItemId(), itemModifiers);
            }

            itemModifiers.add(view);
        }

        List<PublicMenuItemView> result = new ArrayList<>();

        for (var item : items) {
            var itemModifiers = modifiersByItem.get(item.id());

            if (itemModifiers == null) {
                itemModifiers = List.of();
            }

            result.add(new PublicMenuItemView(
                    item.id(),
                    item.name(),
                    item.description(),
                    item.basePrice(),
                    item.category(),
                    item.available(),
                    List.copyOf(itemModifiers), item.photo()));
        }

        return List.copyOf(result);
    }
}
