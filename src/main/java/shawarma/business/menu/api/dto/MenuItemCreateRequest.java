package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import shawarma.shared.menu.MenuCategory;

@JsonIgnoreProperties(ignoreUnknown = true)
public record MenuItemCreateRequest(
        @NotNull String name,
        String description,
        @NotNull @JsonProperty("base_price") BigDecimal basePrice,
        @NotNull MenuCategory category,
        @NotNull @JsonProperty("cooking_time") Integer cookingTime) {}
