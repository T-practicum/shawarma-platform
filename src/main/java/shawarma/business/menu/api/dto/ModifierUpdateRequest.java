package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import java.math.BigDecimal;
import shawarma.business.menu.application.MenuCommandService.ModifierUpdate;
import shawarma.shared.menu.ModifierType;
import tools.jackson.databind.annotation.JsonDeserialize;

@Schema(minProperties = 1, additionalProperties = Schema.AdditionalPropertiesValue.FALSE,
		description = "Хотя бы одно поле. Отсутствующие поля сохраняются. Тип и цена проверяются с учётом сохранённых значений; EXCLUSION должен быть бесплатным.")
public class ModifierUpdateRequest {
	private String name;
	private BigDecimal price;
	private ModifierType type;

	@JsonSetter(value = "name", nulls = Nulls.FAIL)
	@Schema(type = "string", minLength = 1, maxLength = 100,
			description = "Название не может состоять только из пробельных символов.")
	public void setName(Object value) {
		if (!(value instanceof String text)) {
			throw new IllegalArgumentException("name должен быть строкой");
		}
		name = text;
	}

	@JsonSetter(value = "price", nulls = Nulls.FAIL)
	@JsonDeserialize(using = MenuPriceDeserializer.class)
	@Schema(minimum = "0", maximum = "99999999.99", multipleOf = 0.01)
	public void setPrice(BigDecimal value) { price = value; }

	@JsonSetter(value = "type", nulls = Nulls.FAIL)
	@Schema(implementation = ModifierType.class)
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
