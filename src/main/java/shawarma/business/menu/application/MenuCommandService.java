package shawarma.business.menu.application;

import java.math.BigDecimal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.menu.application.MenuItemView.ModifierView;
import shawarma.business.menu.persistence.MenuItemEntity;
import shawarma.business.menu.persistence.MenuItemRepository;
import shawarma.business.menu.persistence.ModifierEntity;
import shawarma.business.menu.persistence.ModifierRepository;
import shawarma.business.place.persistence.PlaceRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.shared.menu.MenuCategory;
import shawarma.shared.menu.ModifierType;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('MANAGER')")
@Transactional
public class MenuCommandService {

	private final PlaceAccessGuard access;
	private final PlaceRepository places;
	private final MenuItemRepository menu;
	private final ModifierRepository modifiers;

	public record ItemUpdate(String name, String description, boolean descriptionPresent, BigDecimal basePrice,
			MenuCategory category, Integer cookingTime, Boolean archived) {}

	public record ModifierUpdate(String name, BigDecimal price, ModifierType type) {}

	public MenuItemView createItem(long placeId, String name, String description, BigDecimal basePrice,
			MenuCategory category, Integer cookingTime) {
		access.checkAccess(placeId);
		if (!places.existsById(placeId)) {
			throw notFound("Точка не найдена");
		}
		validateItem(name, basePrice, category, cookingTime);
		var item = menu.save(new MenuItemEntity(placeId, name, description, basePrice, category, cookingTime));
		return MenuItemView.from(item, List.of());
	}

	public MenuItemView updateItem(long placeId, long itemId, ItemUpdate update) {
		var item = lockItem(placeId, itemId);
		String name = update.name() == null ? item.getName() : update.name();
		String description = update.descriptionPresent() ? update.description() : item.getDescription();
		BigDecimal price = update.basePrice() == null ? item.getBasePrice() : update.basePrice();
		MenuCategory category = update.category() == null ? item.getCategory() : update.category();
		int cookingTime = update.cookingTime() == null ? item.getCookingTime() : update.cookingTime();
		boolean archived = update.archived() == null ? item.isArchived() : update.archived();
		validateItem(name, price, category, cookingTime);
		item.update(name, description, price, category, cookingTime, archived);
		return MenuItemView.from(item, modifiers.findAllByPlaceIdAndMenuItemIds(placeId, List.of(itemId)));
	}

	public ModifierView createModifier(long placeId, long itemId, String name, BigDecimal price,
			ModifierType type, boolean available) {
		lockItem(placeId, itemId);
		validateModifier(name, price, type);
		return ModifierView.from(modifiers.save(new ModifierEntity(itemId, name, price, type, available)));
	}

	public ModifierView updateModifier(long placeId, long itemId, long modifierId, ModifierUpdate update) {
		lockItem(placeId, itemId);
		var modifier = modifiers.lock(itemId, modifierId).orElseThrow(() -> notFound("Модификатор не найден"));
		String name = update.name() == null ? modifier.getName() : update.name();
		BigDecimal price = update.price() == null ? modifier.getPrice() : update.price();
		ModifierType type = update.type() == null ? modifier.getType() : update.type();
		validateModifier(name, price, type);
		modifier.update(name, price, type);
		return ModifierView.from(modifier);
	}

	public void deleteModifier(long placeId, long itemId, long modifierId) {
		lockItem(placeId, itemId);
		var modifier = modifiers.lock(itemId, modifierId).orElseThrow(() -> notFound("Модификатор не найден"));
		modifiers.delete(modifier);
	}

	private MenuItemEntity lockItem(long placeId, long itemId) {
		access.checkAccess(placeId);
		var items = menu.lockAll(placeId, List.of(itemId));
		if (items.isEmpty()) {
			menu.findPlaceId(itemId).ifPresent(access::checkAccess);
			throw notFound("Блюдо не найдено");
		}
		return items.getFirst();
	}

	private static void validateItem(String name, BigDecimal price, MenuCategory category, Integer cookingTime) {
		validateName(name, 150);
		validatePrice(price, BigDecimal.ONE);
		if (category == null || cookingTime == null || cookingTime < 1) {
			throw invalid("Укажите категорию и положительное целое время приготовления");
		}
	}

	private static void validateModifier(String name, BigDecimal price, ModifierType type) {
		validateName(name, 100);
		validatePrice(price, BigDecimal.ZERO);
		if (type == null || (type == ModifierType.EXCLUSION && price.signum() != 0)) {
			throw invalid("Укажите тип модификатора; цена EXCLUSION должна быть равна 0");
		}
	}

	private static void validateName(String name, int maxLength) {
		if (name == null || name.isBlank() || name.codePointCount(0, name.length()) > maxLength) {
			throw invalid("Название должно содержать от 1 до " + maxLength + " символов и не состоять только из пробелов");
		}
	}

	private static void validatePrice(BigDecimal price, BigDecimal minimum) {
		if (price == null || price.compareTo(minimum) < 0 || price.compareTo(new BigDecimal("99999999.99")) > 0
				|| price.stripTrailingZeros().scale() > 2) {
			throw invalid("Цена должна быть от " + minimum + " до 99999999.99 с шагом 0.01");
		}
	}

	private static ApiException invalid(String message) {
		return new ApiException(ErrorCode.VALIDATION_ERROR, message);
	}

	private static ApiException notFound(String message) {
		return new ApiException(ErrorCode.RESOURCE_NOT_FOUND, message);
	}
}
