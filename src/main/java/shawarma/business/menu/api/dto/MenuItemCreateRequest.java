package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import lombok.Getter;
import shawarma.shared.menu.MenuCategory;
import tools.jackson.databind.annotation.JsonDeserialize;

@Getter
public class MenuItemCreateRequest {
	@NotNull private String name;
	@Schema(nullable = true) private String description;
	@NotNull @JsonProperty("base_price") private BigDecimal basePrice;
	@NotNull private MenuCategory category;
	@NotNull private Integer cookingTime;

	@JsonSetter("name")
	public void setName(Object value) {
		if (!(value instanceof String text)) {
			throw new IllegalArgumentException("name должен быть строкой");
		}
		name = text;
	}

	@JsonSetter("description")
	public void setDescription(Object value) {
		if (value != null && !(value instanceof String)) {
			throw new IllegalArgumentException("description должен быть строкой или null");
		}
		description = (String) value;
	}

	@JsonSetter("base_price")
	@JsonDeserialize(using = MenuPriceDeserializer.class)
	public void setBasePrice(BigDecimal value) { basePrice = value; }

	@JsonSetter("category")
	public void setCategory(Object value) {
		if (!(value instanceof String text)) {
			throw new IllegalArgumentException("category должен быть строкой");
		}
		category = MenuCategory.valueOf(text);
	}

	@JsonSetter("cooking_time")
	public void setCookingTime(Object value) {
		if (!(value instanceof Integer minutes)) {
			throw new IllegalArgumentException("cooking_time должен быть целым числом int32");
		}
		cookingTime = minutes;
	}
}
