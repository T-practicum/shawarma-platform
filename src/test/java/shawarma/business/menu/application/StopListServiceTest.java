package shawarma.business.menu.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static shawarma.support.BusinessTestFixtures.NOW;
import static shawarma.support.BusinessTestFixtures.menuItem;
import static shawarma.support.BusinessTestFixtures.modifier;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.menu.application.StopListService.Change;
import shawarma.business.menu.application.StopListService.ItemType;
import shawarma.business.menu.persistence.MenuItemRepository;
import shawarma.business.menu.persistence.ModifierRepository;
import shawarma.business.place.persistence.PlaceRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.metrics.BusinessMetrics;

class StopListServiceTest {
    private final PlaceAccessGuard access = mock(PlaceAccessGuard.class);
    private final PlaceRepository places = mock(PlaceRepository.class);
    private final MenuItemRepository menu = mock(MenuItemRepository.class);
    private final ModifierRepository modifiers = mock(ModifierRepository.class);
    private final Clock clock = mock(Clock.class);
    private final BusinessMetrics metrics = new BusinessMetrics(new SimpleMeterRegistry());
    private final StopListService service = new StopListService(access, places, menu, modifiers, clock, metrics);

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void duplicatePairsAreRejectedBeforeAnyDatabaseAccess(boolean secondAvailability) {
        assertThatThrownBy(() -> service.update(
                        1,
                        List.of(
                                new Change(1, ItemType.MENU_ITEM, false),
                                new Change(1, ItemType.MENU_ITEM, secondAvailability))))
                .isInstanceOfSatisfying(
                        ApiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verifyNoInteractions(access, places, menu, modifiers, clock);
    }

    @ParameterizedTest
    @MethodSource("invalidBatches")
    void invalidBatchIsRejectedBeforeAnyDatabaseAccess(List<Change> changes) {
        assertThatThrownBy(() -> service.update(1, changes))
                .isInstanceOfSatisfying(
                        ApiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verifyNoInteractions(access, places, menu, modifiers, clock);
    }

    static Stream<Arguments> invalidBatches() {
        return Stream.of(
                Arguments.of((Object) null),
                Arguments.of(List.of()),
                Arguments.of(Arrays.asList((Change) null)),
                Arguments.of(List.of(new Change(0, ItemType.MENU_ITEM, false))),
                Arguments.of(List.of(new Change(-1, ItemType.MODIFIER, false))),
                Arguments.of(List.of(new Change(1, null, false))));
    }

    @Test
    void mixedBatchLocksParentsThenModifiersAndPreservesOtherFields() {
        when(places.existsById(1L)).thenReturn(true);
        var first = menuItem(5, 1);
        first.setAvailable(false);
        var second = menuItem(10, 1);
        second.update(second.getName(), second.getDescription(), second.getBasePrice(), second.getCategory(), 4, true);
        var unchangedParent = menuItem(7, 1);
        var firstModifier = modifier(10, 10);
        var secondModifier = modifier(11, 7);
        when(modifiers.findReferences(List.of(10L, 11L)))
                .thenReturn(List.of(reference(10, 10, 1), reference(11, 7, 1)));
        when(menu.lockAll(1L, List.of(5L, 7L, 10L))).thenReturn(List.of(first, unchangedParent, second));
        when(modifiers.lockAll(1L, List.of(10L, 11L))).thenReturn(List.of(firstModifier, secondModifier));
        when(clock.instant()).thenReturn(NOW);
        var changes = new ArrayList<>(List.of(
                new Change(11, ItemType.MODIFIER, false),
                new Change(10, ItemType.MENU_ITEM, false),
                new Change(10, ItemType.MODIFIER, false),
                new Change(5, ItemType.MENU_ITEM, true)));

        var result = service.update(1, changes);
        assertThat(first.isAvailable()).isTrue();
        assertThat(second.isAvailable()).isFalse();
        assertThat(second.isArchived()).isTrue();
        assertThat(unchangedParent.isAvailable()).isTrue();
        assertThat(firstModifier.isAvailable()).isFalse();
        assertThat(secondModifier.isAvailable()).isFalse();
        assertThat(firstModifier.getPrice()).isEqualByComparingTo("0.10");
        assertThat(result.updatedAt()).isEqualTo(NOW);
        assertThat(result.items()).containsExactlyElementsOf(changes);
        changes.clear();
        assertThat(result.items()).hasSize(4);
        assertThatThrownBy(() -> result.items().clear()).isInstanceOf(UnsupportedOperationException.class);

        var sequence = inOrder(menu, modifiers, clock);
        sequence.verify(modifiers).findReferences(List.of(10L, 11L));
        sequence.verify(menu).lockAll(1L, List.of(5L, 7L, 10L));
        sequence.verify(modifiers).lockAll(1L, List.of(10L, 11L));
        sequence.verify(clock).instant();
    }

    @Test
    void missingDishDoesNotChangeEarlierValidItem() {
        when(places.existsById(1L)).thenReturn(true);
        var item = menuItem(10, 1);
        when(menu.lockAll(1L, List.of(10L, 11L))).thenReturn(List.of(item));
        assertNotFound(List.of(new Change(10, ItemType.MENU_ITEM, false), new Change(11, ItemType.MENU_ITEM, false)));
        assertThat(item.isAvailable()).isTrue();
        verifyNoInteractions(modifiers, clock);
    }

    @Test
    void modifierMissingAfterLockDoesNotChangeValidDish() {
        when(places.existsById(1L)).thenReturn(true);
        var item = menuItem(10, 1);
        when(modifiers.findReferences(List.of(20L))).thenReturn(List.of(reference(20, 10, 1)));
        when(menu.lockAll(1L, List.of(10L))).thenReturn(List.of(item));
        when(modifiers.lockAll(1L, List.of(20L))).thenReturn(List.of());
        assertNotFound(List.of(new Change(10, ItemType.MENU_ITEM, false), new Change(20, ItemType.MODIFIER, false)));
        assertThat(item.isAvailable()).isTrue();
        verifyNoInteractions(clock);
    }

    @Test
    void missingModifierReferenceIsRejectedBeforeItemLocks() {
        when(places.existsById(1L)).thenReturn(true);
        assertNotFound(List.of(new Change(20, ItemType.MODIFIER, false)));
        verifyNoInteractions(menu, clock);
    }

    @Test
    void foreignModifierReferenceIsRejectedBeforeItemLocks() {
        when(places.existsById(1L)).thenReturn(true);
        when(modifiers.findReferences(List.of(20L))).thenReturn(List.of(reference(20, 10, 2)));
        doThrow(new AccessDeniedException("Чужой модификатор")).when(access).checkAccess(2L);
        assertThatThrownBy(() -> service.update(1, List.of(new Change(20, ItemType.MODIFIER, false))))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(menu, clock);
    }

    @Test
    void missingPlaceDoesNotLockOrChangeItems() {
        assertNotFound(List.of(new Change(10, ItemType.MENU_ITEM, false)));
        verifyNoInteractions(menu, modifiers, clock);
    }

    private void assertNotFound(List<Change> changes) {
        assertThatThrownBy(() -> service.update(1, changes))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private static ModifierRepository.Reference reference(long id, long itemId, long placeId) {
        return new ModifierReference(id, itemId, placeId);
    }

    private record ModifierReference(Long id, Long itemId, Long placeId) implements ModifierRepository.Reference {
        @Override
        public Long getId() {
            return id;
        }

        @Override
        public Long getMenuItemId() {
            return itemId;
        }

        @Override
        public Long getPlaceId() {
            return placeId;
        }
    }
}
