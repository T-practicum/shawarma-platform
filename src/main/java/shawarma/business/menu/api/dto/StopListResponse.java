package shawarma.business.menu.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import shawarma.business.menu.application.StopListService.Result;

public record StopListResponse(
        @JsonProperty("place_id") long placeId,
        @JsonProperty("updated_at") Instant updatedAt,
        List<StopListItem> items) {
    public static StopListResponse from(Result result) {
        return new StopListResponse(
                result.placeId(),
                result.updatedAt(),
                result.items().stream().map(StopListItem::from).toList());
    }
}
