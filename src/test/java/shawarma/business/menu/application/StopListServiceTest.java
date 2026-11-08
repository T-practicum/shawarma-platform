package shawarma.business.menu.application;

import java.time.Clock;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import shawarma.business.auth.application.PlaceAccessGuard;
import shawarma.business.menu.application.StopListService.Change;
import shawarma.business.menu.application.StopListService.ItemType;
import shawarma.business.menu.persistence.MenuItemRepository;
import shawarma.business.menu.persistence.ModifierRepository;
import shawarma.business.place.persistence.PlaceRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class StopListServiceTest {
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void duplicatePairsAreRejectedBeforeAnyDatabaseAccess(boolean secondAvailability) {
		var access = mock(PlaceAccessGuard.class);
		var places = mock(PlaceRepository.class);
		var menu = mock(MenuItemRepository.class);
		var modifiers = mock(ModifierRepository.class);
		var clock = mock(Clock.class);
		var service = new StopListService(access, places, menu, modifiers, clock);
		assertThatThrownBy(() -> service.update(1, List.of(new Change(1, ItemType.MENU_ITEM, false),
				new Change(1, ItemType.MENU_ITEM, secondAvailability))))
				.isInstanceOfSatisfying(ApiException.class, error -> org.assertj.core.api.Assertions.assertThat(error.getCode())
						.isEqualTo(ErrorCode.VALIDATION_ERROR));
		verifyNoInteractions(access, places, menu, modifiers, clock);
	}
}
