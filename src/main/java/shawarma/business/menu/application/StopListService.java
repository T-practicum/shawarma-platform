package shawarma.business.menu.application;

import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.menu.persistence.MenuItemEntity;
import shawarma.business.menu.persistence.MenuItemRepository;
import shawarma.business.menu.persistence.ModifierEntity;
import shawarma.business.menu.persistence.ModifierRepository;
import shawarma.business.place.persistence.PlaceRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.metrics.BusinessMetrics;

@Service
@RequiredArgsConstructor
public class StopListService {

    private final PlaceAccessGuard access;
    private final PlaceRepository places;
    private final MenuItemRepository menu;
    private final ModifierRepository modifiers;
    private final Clock clock;
    private final BusinessMetrics metrics;

    public enum ItemType {
        MENU_ITEM,
        MODIFIER
    }

    public record Change(long id, ItemType type, boolean available) {}

    public record Result(long placeId, Instant updatedAt, List<Change> items) {

        public Result {
            items = List.copyOf(items);
        }
    }

    private record Key(ItemType type, long id) {}

    @PreAuthorize("hasAnyRole('COOK', 'MANAGER')")
    @Transactional
    public Result update(long placeId, List<Change> changes) {
        validate(changes);
        access.checkAccess(placeId);
        if (!places.existsById(placeId)) {
            throw notFound();
        }

        List<Long> modifierIds = extractModifierIds(changes);
        List<Long> itemIds = collectItemIdsToLock(changes, modifierIds);

        // все операции меню блокируют сначала блюда по возрастанию ID, затем модификаторы (защита от дедлоков)
        Map<Long, MenuItemEntity> lockedItems = lockItems(placeId, itemIds);
        Map<Long, ModifierEntity> lockedModifiers = lockModifiers(placeId, modifierIds);

        Instant now = clock.instant();
        for (var change : changes) {
            switch (change.type()) {
                case MENU_ITEM -> lockedItems.get(change.id()).setAvailable(change.available());
                case MODIFIER -> lockedModifiers.get(change.id()).setAvailable(change.available());
            }
            metrics.recordStopListChange(placeId, change.type().name(), change.available());
        }
        return new Result(placeId, now, changes);
    }

    private List<Long> extractModifierIds(List<Change> changes) {
        return changes.stream()
                .filter(change -> change.type() == ItemType.MODIFIER)
                .map(Change::id)
                .sorted()
                .toList();
    }

    // собирает ID всех блюд для блокировки, как переданных напрямую, так и родительских блюд для модификаторов
    private List<Long> collectItemIdsToLock(List<Change> changes, List<Long> modifierIds) {
        var itemIds = changes.stream()
                .filter(change -> change.type() == ItemType.MENU_ITEM)
                .map(Change::id)
                .collect(Collectors.toCollection(TreeSet::new));

        if (!modifierIds.isEmpty()) {
            var references = modifiers.findReferences(modifierIds);
            if (references.size() != modifierIds.size()) {
                throw notFound();
            }
            for (var reference : references) {
                access.checkAccess(reference.getPlaceId());
                itemIds.add(reference.getMenuItemId());
            }
        }
        return List.copyOf(itemIds);
    }

    private Map<Long, MenuItemEntity> lockItems(long placeId, List<Long> itemIds) {
        var lockedItems = menu.lockAll(placeId, itemIds).stream()
                .collect(Collectors.toMap(MenuItemEntity::getId, Function.identity()));

        for (long id : itemIds) {
            if (!lockedItems.containsKey(id)) {
                // если у другой точки - 403, нет вообще - 404
                menu.findPlaceId(id).ifPresent(access::checkAccess);
                throw notFound();
            }
        }
        return lockedItems;
    }

    private Map<Long, ModifierEntity> lockModifiers(long placeId, List<Long> modifierIds) {
        if (modifierIds.isEmpty()) {
            return Map.of();
        }
        List<ModifierEntity> lockedModifiers = modifiers.lockAll(placeId, modifierIds);
        if (lockedModifiers.size() != modifierIds.size()) {
            throw notFound();
        }
        return lockedModifiers.stream().collect(Collectors.toMap(ModifierEntity::getId, Function.identity()));
    }

    private static void validate(List<Change> changes) {
        if (changes == null || changes.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Стоп-лист должен содержать хотя бы один элемент");
        }
        var seenKeys = new HashSet<Key>();
        for (var change : changes) {
            boolean isInvalid = change == null || change.id() < 1 || change.type() == null;
            if (isInvalid || !seenKeys.add(new Key(change.type(), change.id()))) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "Некорректный элемент или повтор пары (type, id)");
            }
        }
    }

    private static ApiException notFound() {
        return new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Точка или элемент стоп-листа не найдены");
    }
}
