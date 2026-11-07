package shawarma.business.menu.application;

import java.math.BigDecimal;
import java.util.List;
import shawarma.shared.menu.MenuCategory;
import shawarma.shared.menu.ModifierType;

public record MenuItemView(long id, long placeId, String name, String description, BigDecimal basePrice,
		MenuCategory category, boolean available, boolean archived, int cookingTime, List<ModifierView> modifiers) {

	public record ModifierView(long id, String name, BigDecimal price, ModifierType type, boolean available) {
	}
}
