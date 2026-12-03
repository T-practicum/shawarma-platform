package shawarma.business.menu.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static shawarma.support.BusinessTestFixtures.menuItem;
import static shawarma.support.BusinessTestFixtures.modifier;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.menu.persistence.MenuItemRepository;
import shawarma.business.menu.persistence.ModifierRepository;
import shawarma.business.place.persistence.PlaceRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

class MenuQueryServiceTest {

    private final PlaceAccessGuard access = mock(PlaceAccessGuard.class);
    private final PlaceRepository places = mock(PlaceRepository.class);
    private final MenuItemRepository menu = mock(MenuItemRepository.class);
    private final ModifierRepository modifiers = mock(ModifierRepository.class);
    private final MenuQueryService service = new MenuQueryService(access, places, menu, modifiers);

    @Test
    void groupsModifiersByDishAndKeepsDishesWithoutModifiers() {
        var archived = menuItem(10, 1);
        archived.update(archived.getName(), null, archived.getBasePrice(), archived.getCategory(), 4, true);
        var unavailable = menuItem(11, 1);
        unavailable.setAvailable(false);
        when(menu.findAllByPlaceIdOrderByIdAsc(1L)).thenReturn(List.of(archived, unavailable, menuItem(12, 1)));
        when(modifiers.findAllByPlaceIdAndMenuItemIds(1L, List.of(10L, 11L, 12L)))
                .thenReturn(List.of(modifier(20, 11), modifier(21, 10), modifier(22, 11)));

        var result = service.getMenu(1);
        assertThat(result).extracting(MenuItemView::id).containsExactly(10L, 11L, 12L);
        assertThat(result.get(0).archived()).isTrue();
        assertThat(result.get(1).available()).isFalse();
        assertThat(result.get(0).modifiers())
                .extracting(MenuItemView.ModifierView::id)
                .containsExactly(21L);
        assertThat(result.get(1).modifiers())
                .extracting(MenuItemView.ModifierView::id)
                .containsExactly(20L, 22L);
        assertThat(result.get(2).modifiers()).isEmpty();
    }

    @Test
    void existingPlaceWithEmptyMenuDoesNotQueryModifiers() {
        when(places.existsById(1L)).thenReturn(true);
        assertThat(service.getMenu(1)).isEmpty();
        assertThat(service.getStopList(1)).isEmpty();
        verifyNoInteractions(modifiers);
    }

    @Test
    void emptyMenuForMissingPlaceReturnsNotFound() {
        assertThatThrownBy(() -> service.getMenu(1))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThatThrownBy(() -> service.getStopList(1))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        verifyNoInteractions(modifiers);
    }

    @Test
    void foreignPlaceIsRejectedBeforeAnyRepositoryQuery() {
        doThrow(new AccessDeniedException("Чужая точка")).when(access).checkAccess(2L);
        assertThatThrownBy(() -> service.getMenu(2)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.getStopList(2)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(places, menu, modifiers);
    }
}
