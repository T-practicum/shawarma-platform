package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import lombok.Getter;
import shawarma.shared.menu.ModifierType;

@Getter
public class ModifierCreateRequest {
    @NotNull
    @JsonSetter
    private String name;

    @NotNull
    @JsonSetter
    private BigDecimal price;

    @NotNull
    @JsonSetter
    private ModifierType type;

    @JsonSetter(value = "is_available", nulls = Nulls.FAIL)
    private boolean available = true;
}
