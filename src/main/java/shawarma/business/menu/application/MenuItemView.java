package shawarma.business.menu.application;

import java.math.BigDecimal;
import java.util.List;
import shawarma.business.menu.persistence.MenuItemEntity;
import shawarma.business.menu.persistence.ModifierEntity;
import shawarma.shared.media.PhotoView;
import shawarma.shared.menu.MenuCategory;
import shawarma.shared.menu.ModifierType;

public record MenuItemView(
        long id,
        long placeId,
        String name,
        String description,
        BigDecimal basePrice,
        MenuCategory category,
        boolean available,
        boolean archived,
        int cookingTime,
        List<ModifierView> modifiers,
        PhotoView photo) {

    public MenuItemView {
        modifiers = List.copyOf(modifiers);
    }

    static MenuItemView from(MenuItemEntity item, List<ModifierEntity> modifiers) {
        return new MenuItemView(
                item.getId(),
                item.getPlaceId(),
                item.getName(),
                item.getDescription(),
                item.getBasePrice(),
                item.getCategory(),
                item.isAvailable(),
                item.isArchived(),
                item.getCookingTime(),
                modifiers.stream().map(ModifierView::from).toList(),
                item.isArchived() || item.getPhoto() == null
                        ? null
                        : item.getPhoto().publishedPhoto());
    }

    public record ModifierView(long id, String name, BigDecimal price, ModifierType type, boolean available) {
        static ModifierView from(ModifierEntity modifier) {
            return new ModifierView(
                    modifier.getId(),
                    modifier.getName(),
                    modifier.getPrice(),
                    modifier.getType(),
                    modifier.isAvailable());
        }
    }
}
