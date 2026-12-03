package shawarma.business.menu.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static shawarma.support.BusinessTestFixtures.menuItem;
import static shawarma.support.BusinessTestFixtures.modifier;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.menu.application.MenuCommandService.ItemUpdate;
import shawarma.business.menu.application.MenuCommandService.ModifierUpdate;
import shawarma.business.menu.persistence.MenuItemEntity;
import shawarma.business.menu.persistence.MenuItemRepository;
import shawarma.business.menu.persistence.ModifierEntity;
import shawarma.business.menu.persistence.ModifierRepository;
import shawarma.business.place.persistence.PlaceRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.shared.menu.MenuCategory;
import shawarma.shared.menu.ModifierType;

class MenuCommandServiceTest {

    private final PlaceAccessGuard access = mock(PlaceAccessGuard.class);
    private final PlaceRepository places = mock(PlaceRepository.class);
    private final MenuItemRepository menu = mock(MenuItemRepository.class);
    private final ModifierRepository modifiers = mock(ModifierRepository.class);
    private final MenuCommandService service = new MenuCommandService(access, places, menu, modifiers);

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " \t\n", "\u2003"})
    void rejectsMissingOrBlankDishName(String name) {
        when(places.existsById(1L)).thenReturn(true);
        assertInvalid(() -> service.createItem(1, name, null, BigDecimal.ONE, MenuCategory.SHAWARMA, 4));
        verifyNoInteractions(menu, modifiers);
    }

    @ParameterizedTest
    @MethodSource("invalidItemValues")
    void rejectsInvalidDishBeforeSaving(BigDecimal price, MenuCategory category, Integer cookingTime) {
        when(places.existsById(1L)).thenReturn(true);
        assertInvalid(() -> service.createItem(1, "Шаурма", null, price, category, cookingTime));
        verifyNoInteractions(menu, modifiers);
    }

    static Stream<Arguments> invalidItemValues() {
        return Stream.of(
                Arguments.of(null, MenuCategory.SHAWARMA, 4),
                Arguments.of(new BigDecimal("0.99"), MenuCategory.SHAWARMA, 4),
                Arguments.of(new BigDecimal("100000000.00"), MenuCategory.SHAWARMA, 4),
                Arguments.of(new BigDecimal("1.001"), MenuCategory.SHAWARMA, 4),
                Arguments.of(BigDecimal.ONE, null, 4),
                Arguments.of(BigDecimal.ONE, MenuCategory.SHAWARMA, null),
                Arguments.of(BigDecimal.ONE, MenuCategory.SHAWARMA, 0),
                Arguments.of(BigDecimal.ONE, MenuCategory.SHAWARMA, -1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.00", "1.000", "99999999.99"})
    void preservesValidDecimalPriceAndUnicodeName(String price) {
        when(places.existsById(1L)).thenReturn(true);
        when(menu.save(any(MenuItemEntity.class))).thenAnswer(invocation -> {
            MenuItemEntity item = invocation.getArgument(0);
            ReflectionTestUtils.setField(item, "id", 10L);
            return item;
        });
        String name = "🙂".repeat(150);
        var result = service.createItem(1, name, null, new BigDecimal(price), MenuCategory.SHAWARMA, 4);
        assertThat(result.name()).isEqualTo(name);
        assertThat(result.basePrice()).isEqualTo(new BigDecimal(price));
        assertThat(result.available()).isTrue();
        assertThat(result.archived()).isFalse();
        assertThat(result.modifiers()).isEmpty();
    }

    @Test
    void rejectsOverlongUnicodeNamesForDishAndModifier() {
        when(places.existsById(1L)).thenReturn(true);
        assertInvalid(() -> service.createItem(1, "🙂".repeat(151), null, BigDecimal.ONE, MenuCategory.SHAWARMA, 4));
        when(menu.lockAll(1L, List.of(10L))).thenReturn(List.of(menuItem(10, 1)));
        assertInvalid(() -> service.createModifier(1, 10, "🙂".repeat(101), BigDecimal.ZERO, ModifierType.ADDON, true));
        verifyNoInteractions(modifiers);
    }

    @Test
    void patchPreservesAbsentDescriptionAndAvailabilityAndCanClearDescription() {
        var item = menuItem(10, 1);
        item.setAvailable(false);
        var addon = modifier(20, 10);
        when(menu.lockAll(1L, List.of(10L))).thenReturn(List.of(item));
        when(modifiers.findAllByPlaceIdAndMenuItemIds(1L, List.of(10L))).thenReturn(List.of(addon));

        var archived = service.updateItem(1, 10, new ItemUpdate(null, null, false, null, null, null, true));
        assertThat(archived.description()).isEqualTo("Описание");
        assertThat(archived.basePrice()).isEqualByComparingTo("250.00");
        assertThat(archived.category()).isEqualTo(MenuCategory.SHAWARMA);
        assertThat(archived.available()).isFalse();
        assertThat(archived.archived()).isTrue();
        assertThat(archived.modifiers())
                .extracting(MenuItemView.ModifierView::id)
                .containsExactly(20L);

        var cleared = service.updateItem(1, 10, new ItemUpdate(null, null, true, null, null, null, false));
        assertThat(cleared.description()).isNull();
        assertThat(cleared.archived()).isFalse();
        assertThat(cleared.available()).isFalse();
    }

    @Test
    void invalidPatchLeavesAllDishFieldsUnchanged() {
        var item = menuItem(10, 1);
        when(menu.lockAll(1L, List.of(10L))).thenReturn(List.of(item));
        var before = MenuItemView.from(item, List.of());
        assertInvalid(() -> service.updateItem(
                1,
                10,
                new ItemUpdate(
                        "Новое название",
                        "Новое описание",
                        true,
                        new BigDecimal("0.99"),
                        MenuCategory.DRINKS,
                        8,
                        true)));
        assertThat(MenuItemView.from(item, List.of())).isEqualTo(before);
        verifyNoInteractions(modifiers);
    }

    @Test
    void modifierPatchValidatesFinalCombinationBeforeMutation() {
        var addon = modifier(20, 10);
        addon.setAvailable(false);
        when(menu.lockAll(1L, List.of(10L))).thenReturn(List.of(menuItem(10, 1)));
        when(modifiers.lock(10L, 20L)).thenReturn(Optional.of(addon));
        assertInvalid(
                () -> service.updateModifier(1, 10, 20, new ModifierUpdate("Без соуса", null, ModifierType.EXCLUSION)));
        assertThat(addon.getName()).isEqualTo("Соус");
        assertThat(addon.getType()).isEqualTo(ModifierType.ADDON);
        assertThat(addon.getPrice()).isEqualByComparingTo("0.10");

        var result = service.updateModifier(
                1, 10, 20, new ModifierUpdate("Без соуса", BigDecimal.ZERO, ModifierType.EXCLUSION));
        assertThat(result.type()).isEqualTo(ModifierType.EXCLUSION);
        assertThat(result.price()).isEqualByComparingTo("0");
        assertThat(result.available()).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"-0.01", "0.001", "100000000.00"})
    void rejectsInvalidModifierPriceWithoutSaving(String price) {
        when(menu.lockAll(1L, List.of(10L))).thenReturn(List.of(menuItem(10, 1)));
        assertInvalid(() -> service.createModifier(
                1, 10, "Соус", price == null ? null : new BigDecimal(price), ModifierType.ADDON, true));
        verifyNoInteractions(modifiers);
    }

    @ParameterizedTest
    @MethodSource("invalidModifierValues")
    void rejectsInvalidModifierNameOrTypeWithoutSaving(String name, BigDecimal price, ModifierType type) {
        when(menu.lockAll(1L, List.of(10L))).thenReturn(List.of(menuItem(10, 1)));
        assertInvalid(() -> service.createModifier(1, 10, name, price, type, true));
        verifyNoInteractions(modifiers);
    }

    static Stream<Arguments> invalidModifierValues() {
        return Stream.of(
                Arguments.of(null, BigDecimal.ZERO, ModifierType.ADDON),
                Arguments.of(" \t", BigDecimal.ZERO, ModifierType.ADDON),
                Arguments.of("Соус", BigDecimal.ZERO, null),
                Arguments.of("Без соуса", new BigDecimal("0.01"), ModifierType.EXCLUSION));
    }

    @Test
    void createsFreeExclusionWithRequestedAvailability() {
        when(menu.lockAll(1L, List.of(10L))).thenReturn(List.of(menuItem(10, 1)));
        when(modifiers.save(any(ModifierEntity.class))).thenAnswer(invocation -> {
            ModifierEntity modifier = invocation.getArgument(0);
            ReflectionTestUtils.setField(modifier, "id", 20L);
            return modifier;
        });
        var result =
                service.createModifier(1, 10, "🙂".repeat(100), new BigDecimal("0.000"), ModifierType.EXCLUSION, false);
        assertThat(result.price()).isEqualTo(new BigDecimal("0.000"));
        assertThat(result.available()).isFalse();
    }

    @Test
    void foreignPlaceIsRejectedBeforeDatabaseAccess() {
        doThrow(new AccessDeniedException("Чужая точка")).when(access).checkAccess(2L);
        assertThatThrownBy(() -> service.createItem(2, "Шаурма", null, BigDecimal.ONE, MenuCategory.SHAWARMA, 4))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(places, menu, modifiers);
    }

    @Test
    void missingPlaceDoesNotSaveDish() {
        assertThatThrownBy(() -> service.createItem(1, "Шаурма", null, BigDecimal.ONE, MenuCategory.SHAWARMA, 4))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        verifyNoInteractions(menu, modifiers);
    }

    @Test
    void missingDishAndForeignDishHaveDifferentErrors() {
        when(menu.lockAll(1L, List.of(10L))).thenReturn(List.of());
        when(menu.findPlaceId(10L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.deleteModifier(1, 10, 20))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        when(menu.findPlaceId(10L)).thenReturn(Optional.of(2L));
        doThrow(new AccessDeniedException("Чужое блюдо")).when(access).checkAccess(2L);
        assertThatThrownBy(() -> service.deleteModifier(1, 10, 20)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(modifiers);
    }

    @Test
    void modifierFromAnotherDishCannotBeDeleted() {
        when(menu.lockAll(1L, List.of(10L))).thenReturn(List.of(menuItem(10, 1)));
        when(modifiers.lock(10L, 20L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.deleteModifier(1, 10, 20))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        verify(modifiers, never()).delete(any());
    }

    private static void assertInvalid(Runnable operation) {
        assertThatThrownBy(operation::run)
                .isInstanceOfSatisfying(
                        ApiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
    }
}
