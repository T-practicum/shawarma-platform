package shawarma.business.menu.api;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.menu.api.dto.StopListItem;
import shawarma.business.menu.api.dto.StopListRequest;
import shawarma.business.menu.api.dto.StopListResponse;
import shawarma.business.menu.application.StopListService;

@RestController
@RequiredArgsConstructor
public class StopListController {
	private final StopListService stopList;

	@PostMapping("/api/v1/business/places/{placeId}/stop-list")
	public StopListResponse update(@PathVariable long placeId, @Valid @RequestBody StopListRequest request) {
		return StopListResponse.from(stopList.update(placeId, request.items().stream().map(StopListItem::toChange).toList()));
	}
}
