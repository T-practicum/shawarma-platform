package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.constraints.AssertTrue;
import java.math.BigDecimal;
import shawarma.business.menu.application.MenuCommandService.ModifierUpdate;
import shawarma.shared.menu.ModifierType;
import tools.jackson.databind.annotation.JsonDeserialize;

public class ModifierUpdateRequest {
	private String name;
	private BigDecimal price;
	private ModifierType type;

	@JsonSetter(value = "name", nulls = Nulls.FAIL)
	public void setName(Object value) {
		if (!(value instanceof String text)) {
			throw new IllegalArgumentException("name должен быть строкой");
		}
		name = text;
	}

	@JsonSetter(value = "price", nulls = Nulls.FAIL)
	@JsonDeserialize(using = MenuPriceDeserializer.class)
	public void setPrice(BigDecimal value) { price = value; }

	@JsonSetter(value = "type", nulls = Nulls.FAIL)
	public void setType(Object value) {
		if (!(value instanceof String text)) {
			throw new IllegalArgumentException("type должен быть строкой");
		}
		type = ModifierType.valueOf(text);
	}

	@JsonAnySetter
	public void rejectUnknownField(String name, Object value) {
		throw new IllegalArgumentException("Неизвестное поле модификатора: " + name);
	}

	@JsonIgnore
	@AssertTrue(message = "Передайте хотя бы одно поле модификатора")
	public boolean isNotEmpty() { return name != null || price != null || type != null; }

	public ModifierUpdate toUpdate() { return new ModifierUpdate(name, price, type); }
}
