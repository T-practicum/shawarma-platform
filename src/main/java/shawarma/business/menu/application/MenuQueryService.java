package shawarma.business.menu.application;

import static java.util.stream.Collectors.groupingBy;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.menu.persistence.MenuItemEntity;
import shawarma.business.menu.persistence.MenuItemRepository;
import shawarma.business.menu.persistence.ModifierEntity;
import shawarma.business.menu.persistence.ModifierRepository;
import shawarma.business.place.persistence.PlaceRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

/** Читает служебное меню менеджера и доступность неархивных блюд для кухни. */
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
        return loadModifiers(placeId, menu.findAllByPlaceIdOrderByIdAsc(placeId));
    }

    @PreAuthorize("hasAnyRole('COOK', 'MANAGER')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<MenuItemView> getStopList(long placeId) {
        access.checkAccess(placeId);
        return loadModifiers(placeId, menu.findAllByPlaceIdAndArchivedFalseOrderByIdAsc(placeId));
    }

    private List<MenuItemView> loadModifiers(long placeId, List<MenuItemEntity> items) {
        if (items.isEmpty()) {
            checkPlaceExists(placeId);
            return List.of();
        }

        var itemIds = items.stream().map(MenuItemEntity::getId).toList();
        var modifiersByItem = modifiers.findAllByPlaceIdAndMenuItemIds(placeId, itemIds).stream()
                .collect(groupingBy(ModifierEntity::getMenuItemId));

        return items.stream()
                .map(item -> {
                    access.checkAccess(item.getPlaceId());
                    return MenuItemView.from(item, modifiersByItem.getOrDefault(item.getId(), List.of()));
                })
                .toList();
    }

    private void checkPlaceExists(long placeId) {
        if (!places.existsById(placeId)) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Точка не найдена");
        }
    }
}
