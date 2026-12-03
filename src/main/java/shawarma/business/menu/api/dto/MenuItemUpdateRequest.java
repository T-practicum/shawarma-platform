package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.constraints.AssertTrue;
import java.math.BigDecimal;
import shawarma.business.menu.application.MenuCommandService.ItemUpdate;
import shawarma.shared.menu.MenuCategory;

/** Только описание допускает явный null; отсутствие поля сохраняет прежнее значение. */
public class MenuItemUpdateRequest {
    private String description;
    private boolean descriptionPresent;

    @JsonSetter(value = "name", nulls = Nulls.FAIL)
    private String name;

    @JsonSetter(value = "base_price", nulls = Nulls.FAIL)
    private BigDecimal basePrice;

    @JsonSetter(value = "category", nulls = Nulls.FAIL)
    private MenuCategory category;

    @JsonSetter(value = "cooking_time", nulls = Nulls.FAIL)
    private Integer cookingTime;

    @JsonSetter(value = "is_archived", nulls = Nulls.FAIL)
    private Boolean archived;

    @JsonSetter("description")
    public void setDescription(String value) {
        descriptionPresent = true;
        description = value;
    }

    @JsonIgnore
    @AssertTrue(message = "Передайте хотя бы одно поле блюда")
    public boolean isNotEmpty() {
        return name != null
                || descriptionPresent
                || basePrice != null
                || category != null
                || cookingTime != null
                || archived != null;
    }

    public ItemUpdate toUpdate() {
        return new ItemUpdate(name, description, descriptionPresent, basePrice, category, cookingTime, archived);
    }
}
