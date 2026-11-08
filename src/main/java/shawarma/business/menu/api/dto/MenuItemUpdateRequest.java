package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.constraints.AssertTrue;
import java.math.BigDecimal;
import shawarma.business.menu.application.MenuCommandService.ItemUpdate;
import shawarma.shared.menu.MenuCategory;
import tools.jackson.databind.annotation.JsonDeserialize;

/** Только описание допускает явный null; отсутствие поля сохраняет прежнее значение. */
public class MenuItemUpdateRequest {
	private String name;
	private String description;
	private boolean descriptionPresent;
	private BigDecimal basePrice;
	private MenuCategory category;
	private Integer cookingTime;
	private Boolean archived;

	@JsonSetter(value = "name", nulls = Nulls.FAIL)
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
		descriptionPresent = true;
		description = (String) value;
	}

	@JsonSetter(value = "base_price", nulls = Nulls.FAIL)
	@JsonDeserialize(using = MenuPriceDeserializer.class)
	public void setBasePrice(BigDecimal value) { basePrice = value; }

	@JsonSetter(value = "category", nulls = Nulls.FAIL)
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

	@JsonSetter(value = "is_archived", nulls = Nulls.FAIL)
	public void setArchived(Object value) {
		if (!(value instanceof Boolean flag)) {
			throw new IllegalArgumentException("is_archived должен быть логическим значением");
		}
		archived = flag;
	}

	@JsonAnySetter
	public void rejectUnknownField(String name, Object value) {
		throw new IllegalArgumentException("Неизвестное поле блюда: " + name);
	}

	@JsonIgnore
	@AssertTrue(message = "Передайте хотя бы одно поле блюда")
	public boolean isNotEmpty() {
		return name != null || descriptionPresent || basePrice != null || category != null || cookingTime != null || archived != null;
	}

	public ItemUpdate toUpdate() {
		return new ItemUpdate(name, description, descriptionPresent, basePrice, category, cookingTime, archived);
	}
}
