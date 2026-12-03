package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.NoArgsConstructor;
import shawarma.business.menu.application.StopListService.Change;
import shawarma.business.menu.application.StopListService.ItemType;

@Getter
@NoArgsConstructor
public class StopListItem {
    @NotNull
    @Positive
    private Long id;

    @NotNull
    private ItemType type;

    @NotNull
    @JsonProperty("is_available")
    private Boolean available;

    @JsonSetter("id")
    public void setId(Object value) {
        if (!(value instanceof Integer) && !(value instanceof Long)) {
            throw new IllegalArgumentException("id должен быть целым числом int64");
        }
        id = ((Number) value).longValue();
    }

    @JsonSetter("type")
    public void setType(Object value) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException("type должен быть MENU_ITEM или MODIFIER");
        }
        type = ItemType.valueOf(text);
    }

    @JsonSetter("is_available")
    public void setAvailable(Object value) {
        if (!(value instanceof Boolean flag)) {
            throw new IllegalArgumentException("is_available должен быть логическим значением");
        }
        available = flag;
    }

    public Change toChange() {
        return new Change(id, type, available);
    }

    public static StopListItem from(Change change) {
        var item = new StopListItem();
        item.id = change.id();
        item.type = change.type();
        item.available = change.available();
        return item;
    }
}
