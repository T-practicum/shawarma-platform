package shawarma.business.menu.api;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.menu.api.dto.MenuItemResponse;
import shawarma.business.menu.application.MenuQueryService;

@RestController
@RequestMapping("/api/v1/business/places/{placeId}/menu")
@RequiredArgsConstructor
public class MenuController {

	private final MenuQueryService menu;

	@GetMapping
	public List<MenuItemResponse> getMenu(@PathVariable long placeId) {
		return menu.getMenu(placeId).stream().map(MenuItemResponse::from).toList();
	}
}
