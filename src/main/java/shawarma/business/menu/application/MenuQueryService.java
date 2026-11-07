package shawarma.business.menu.application;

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

import static java.util.stream.Collectors.groupingBy;

/** Возвращает менеджеру меню его точки с модификаторами, включая архивные и недоступные блюда. */
@Service
@RequiredArgsConstructor
public class MenuQueryService {

	private final PlaceAccessGuard access;
	private final PlaceRepository places;
	private final MenuItemRepository menu;
	private final ModifierRepository modifiers;

	@PreAuthorize("hasRole('MANAGER')")
	@Transactional(readOnly = true)
	public List<MenuItemView> getMenu(long placeId) {
		access.checkAccess(placeId);

		var items = menu.findAllByPlaceIdOrderByIdAsc(placeId);
		if (items.isEmpty()) {
			checkPlaceExists(placeId);
			return List.of();
		}

		var itemIds = items.stream().map(MenuItemEntity::getId).toList();
		var modifiersByItem = modifiers.findAllByPlaceIdAndMenuItemIds(placeId, itemIds).stream()
				.collect(groupingBy(ModifierEntity::getMenuItemId));

		return items.stream().map(item -> {
			access.checkAccess(item.getPlaceId());
			return toMenuItemView(item, modifiersByItem.getOrDefault(item.getId(), List.of()));
		}).toList();
	}

	private void checkPlaceExists(long placeId) {
		if (!places.existsById(placeId)) {
			throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Точка не найдена");
		}
	}

	private static MenuItemView toMenuItemView(MenuItemEntity item, List<ModifierEntity> modifiers) {
		var modifierViews = modifiers.stream().map(MenuQueryService::toModifierView).toList();
		return new MenuItemView(item.getId(), item.getPlaceId(), item.getName(), item.getDescription(),
				item.getBasePrice(), item.getCategory(), item.isAvailable(), item.isArchived(),
				item.getCookingTime(), modifierViews);
	}

	private static ModifierView toModifierView(ModifierEntity modifier) {
		return new ModifierView(modifier.getId(), modifier.getName(), modifier.getPrice(),
				modifier.getType(), modifier.isAvailable());
	}
}
