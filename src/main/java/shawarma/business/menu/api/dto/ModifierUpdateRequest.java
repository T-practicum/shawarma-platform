package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.constraints.AssertTrue;
import java.math.BigDecimal;
import shawarma.business.menu.application.MenuCommandService.ModifierUpdate;
import shawarma.shared.menu.ModifierType;

public class ModifierUpdateRequest {
    @JsonSetter(value = "name", nulls = Nulls.FAIL)
    private String name;

    @JsonSetter(value = "price", nulls = Nulls.FAIL)
    private BigDecimal price;

    @JsonSetter(value = "type", nulls = Nulls.FAIL)
    private ModifierType type;

    @JsonIgnore
    @AssertTrue(message = "Передайте хотя бы одно поле модификатора")
    public boolean isNotEmpty() {
        return name != null || price != null || type != null;
    }

    public ModifierUpdate toUpdate() {
        return new ModifierUpdate(name, price, type);
    }
}
