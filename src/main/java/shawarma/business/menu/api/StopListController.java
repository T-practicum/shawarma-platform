package shawarma.business.menu.api;

import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.menu.api.dto.MenuItemResponse;
import shawarma.business.menu.api.dto.StopListItem;
import shawarma.business.menu.api.dto.StopListRequest;
import shawarma.business.menu.api.dto.StopListResponse;
import shawarma.business.menu.application.MenuQueryService;
import shawarma.business.menu.application.StopListService;

@RestController
@RequiredArgsConstructor
public class StopListController {
    private final StopListService stopList;
    private final MenuQueryService menu;

    @GetMapping("/api/v1/business/places/{placeId}/stop-list")
    public List<MenuItemResponse> getStopList(@PathVariable long placeId) {
        return menu.getStopList(placeId).stream().map(MenuItemResponse::from).toList();
    }

    @PostMapping("/api/v1/business/places/{placeId}/stop-list")
    public StopListResponse update(@PathVariable long placeId, @Valid @RequestBody StopListRequest request) {
        return StopListResponse.from(stopList.update(
                placeId, request.items().stream().map(StopListItem::toChange).toList()));
    }
}
