package shawarma.business.review.api;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.review.api.dto.PlaceReviewsResponse;
import shawarma.business.review.application.PlaceReviewService;

@RestController
@RequestMapping("/api/v1/business/places/{placeId}/reviews")
@RequiredArgsConstructor
public class PlaceReviewController {

    private final PlaceReviewService reviews;

    @GetMapping
    public PlaceReviewsResponse listPlaceReviews(
            @PathVariable long placeId,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String cursor) {
        return PlaceReviewsResponse.from(reviews.list(placeId, limit, cursor));
    }
}
