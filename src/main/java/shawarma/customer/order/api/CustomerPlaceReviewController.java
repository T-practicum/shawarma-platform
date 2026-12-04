package shawarma.customer.order.api;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shawarma.customer.order.api.dto.CustomerPlaceReviewsResponse;
import shawarma.customer.order.application.CustomerPlaceReviewService;

@RestController
@RequestMapping("/api/v1/places/{placeId}/reviews")
@RequiredArgsConstructor
public class CustomerPlaceReviewController {

    private final CustomerPlaceReviewService reviews;

    @GetMapping
    public CustomerPlaceReviewsResponse listCustomerPlaceReviews(
            @PathVariable long placeId,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String cursor) {
        return CustomerPlaceReviewsResponse.from(reviews.list(placeId, limit, cursor));
    }
}
