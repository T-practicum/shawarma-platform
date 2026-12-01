package shawarma.business.review.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.review.api.dto.PlaceReviewsResponse;
import shawarma.business.review.application.PlaceReviewService;
import shawarma.common.error.ErrorResponse;

@RestController
@RequestMapping("/api/v1/business/places/{placeId}/reviews")
@RequiredArgsConstructor
public class PlaceReviewController {

	private final PlaceReviewService reviews;

	@Operation(operationId = "listPlaceReviews", summary = "Отзывы о заказах своей точки",
			description = "Доступно менеджеру точки. Отзывы идут от новых к старым. "
					+ "Для следующей страницы передайте next_cursor в параметре cursor.")
	@ApiResponse(responseCode = "200", description = "Страница отзывов", useReturnTypeSchema = true)
	@ApiResponse(responseCode = "400", description = "Некорректный идентификатор точки, лимит или курсор",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
	@ApiResponse(responseCode = "401", description = "Требуется аутентификация",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
	@ApiResponse(responseCode = "403", description = "Требуется роль менеджера этой точки",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
	@GetMapping
	public PlaceReviewsResponse listPlaceReviews(@PathVariable long placeId,
			@Parameter(schema = @Schema(minimum = "1", maximum = "100")) @RequestParam(defaultValue = "20") int limit,
			@RequestParam(required = false) String cursor) {
		return PlaceReviewsResponse.from(reviews.list(placeId, limit, cursor));
	}
}
