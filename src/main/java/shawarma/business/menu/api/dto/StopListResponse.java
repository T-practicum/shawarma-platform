package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import shawarma.business.menu.application.StopListService.ItemType;
import shawarma.business.menu.application.StopListService.Result;

public record StopListResponse(
        @JsonProperty("place_id") long placeId,
        @JsonProperty("updated_at") Instant updatedAt,
        List<Item> items) {

    public StopListResponse {
        items = List.copyOf(items);
    }

    public static StopListResponse from(Result result) {
        return new StopListResponse(
                result.placeId(),
                result.updatedAt(),
                result.items().stream()
                        .map(change -> new Item(change.id(), change.type(), change.available()))
                        .toList());
    }

    public record Item(
            long id,
            ItemType type,
            @JsonProperty("is_available") boolean available) {}
}
