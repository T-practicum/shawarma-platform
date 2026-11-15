package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import lombok.Getter;
import shawarma.shared.menu.ModifierType;
import tools.jackson.databind.annotation.JsonDeserialize;

@Getter
public class ModifierCreateRequest {
	@NotNull private String name;
	@NotNull private BigDecimal price;
	@NotNull private ModifierType type;
	@JsonProperty("is_available") private boolean available = true;

	@JsonSetter("name")
	public void setName(Object value) {
		if (!(value instanceof String text)) {
			throw new IllegalArgumentException("name должен быть строкой");
		}
		name = text;
	}

	@JsonSetter("price")
	@JsonDeserialize(using = MenuPriceDeserializer.class)
	public void setPrice(BigDecimal value) { price = value; }

	@JsonSetter("type")
	public void setType(Object value) {
		if (!(value instanceof String text)) {
			throw new IllegalArgumentException("type должен быть строкой");
		}
		type = ModifierType.valueOf(text);
	}

	@JsonSetter(value = "is_available", nulls = Nulls.FAIL)
	public void setAvailable(Object value) {
		if (!(value instanceof Boolean flag)) {
			throw new IllegalArgumentException("is_available должен быть логическим значением");
		}
		available = flag;
	}

	@JsonAnySetter
	public void rejectUnknownField(String name, Object value) {
		throw new IllegalArgumentException("Неизвестное поле модификатора: " + name);
	}
}
