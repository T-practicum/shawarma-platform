package shawarma.business.place.api;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.place.api.dto.ManagedPlaceResponse;
import shawarma.business.place.api.dto.PlacePauseRequest;
import shawarma.business.place.api.dto.PlaceResponse;
import shawarma.business.place.api.dto.PlaceScheduleUpdateRequest;
import shawarma.business.place.api.dto.PlaceStatusResponse;
import shawarma.business.place.application.PlaceService;
import shawarma.business.place.application.PlaceQueryService;

@RestController
@RequestMapping("/api/v1/business/places")
@RequiredArgsConstructor
public class PlaceController {

	private final PlaceService places;
	private final PlaceQueryService queries;

	@GetMapping
	@SecurityRequirements
	public List<PlaceResponse> list() {
		return queries.list().stream().map(PlaceResponse::from).toList();
	}

	@GetMapping("/{placeId}")
	@SecurityRequirements
	public PlaceResponse get(@PathVariable long placeId) {
		return PlaceResponse.from(queries.get(placeId));
	}

	@GetMapping("/{placeId}/status")
	public ManagedPlaceResponse status(@PathVariable long placeId) {
		return ManagedPlaceResponse.from(places.status(placeId));
	}

	@PatchMapping("/{placeId}/schedule")
	public ManagedPlaceResponse updateSchedule(@PathVariable long placeId, @Valid @RequestBody PlaceScheduleUpdateRequest request) {
		return ManagedPlaceResponse.from(places.updateSchedule(placeId, request.toUpdate()));
	}

	@PostMapping("/{placeId}/pause")
	public PlaceStatusResponse pause(@PathVariable long placeId, @Valid @RequestBody PlacePauseRequest request) {
		return PlaceStatusResponse.from(places.pause(placeId, request.pauseMinutes()));
	}

	@PostMapping("/{placeId}/resume")
	public PlaceStatusResponse resume(@PathVariable long placeId) {
		return PlaceStatusResponse.from(places.resume(placeId));
	}
}
