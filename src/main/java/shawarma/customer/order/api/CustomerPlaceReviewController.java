package shawarma.customer.order.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shawarma.common.error.ErrorResponse;
import shawarma.customer.order.api.dto.CustomerPlaceReviewsResponse;
import shawarma.customer.order.application.CustomerPlaceReviewService;

@RestController
@RequestMapping("/api/v1/places/{placeId}/reviews")
@RequiredArgsConstructor
@Tag(name = "Catalog")
public class CustomerPlaceReviewController {

    private final CustomerPlaceReviewService reviews;

    @Operation(operationId = "listCustomerPlaceReviews", summary = "Отзывы о заказах точки",
            description = "Доступно авторизованным клиентам. Отзывы идут от новых к старым. "
                    + "Для следующей страницы передайте next_cursor в параметре cursor.")
    @ApiResponse(responseCode = "200", description = "Страница отзывов", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Некорректный идентификатор точки, лимит или курсор",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "401", description = "Требуется аутентификация",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "403", description = "Требуется роль клиента",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "404", description = "Точка не найдена",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @GetMapping
    public CustomerPlaceReviewsResponse listCustomerPlaceReviews(@PathVariable long placeId,
            @Parameter(schema = @Schema(minimum = "1", maximum = "100")) @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String cursor) {
        return CustomerPlaceReviewsResponse.from(reviews.list(placeId, limit, cursor));
    }
}
