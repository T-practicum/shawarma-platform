package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import shawarma.business.menu.application.MenuItemView;
import shawarma.shared.menu.MenuCategory;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record MenuItemResponse(long id, @JsonProperty("place_id") long placeId, String name,
		@Schema(nullable = true) String description,
		@JsonProperty("base_price") BigDecimal basePrice, MenuCategory category,
		@JsonProperty("is_available") boolean available, @JsonProperty("is_archived") boolean archived,
		@JsonProperty("cooking_time") int cookingTime, List<MenuModifierResponse> modifiers) {

	public static MenuItemResponse from(MenuItemView item) {
		return new MenuItemResponse(item.id(), item.placeId(), item.name(), item.description(), item.basePrice(),
				item.category(), item.available(), item.archived(), item.cookingTime(),
				item.modifiers().stream().map(MenuModifierResponse::from).toList());
	}
}
