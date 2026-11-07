package shawarma.business.place.api;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.place.api.dto.PlacePauseRequest;
import shawarma.business.place.api.dto.PlaceStatusResponse;
import shawarma.business.place.application.PlaceService;

@RestController
@RequestMapping("/api/v1/business/places/{placeId}")
@RequiredArgsConstructor
public class PlaceController {

	private final PlaceService places;

	@PostMapping("/pause")
	public PlaceStatusResponse pause(@PathVariable long placeId, @Valid @RequestBody PlacePauseRequest request) {
		return PlaceStatusResponse.from(places.pause(placeId, request.pauseMinutes()));
	}

	@PostMapping("/resume")
	public PlaceStatusResponse resume(@PathVariable long placeId) {
		return PlaceStatusResponse.from(places.resume(placeId));
	}
}
