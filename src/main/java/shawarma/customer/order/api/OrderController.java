
package shawarma.customer.order.api;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.error.ErrorResponse;
import shawarma.customer.auth.security.CustomerPrincipal;
import shawarma.customer.order.api.dto.CompletedOrdersResponse;
import shawarma.customer.order.api.dto.CreateOrderRequest;
import shawarma.customer.order.api.dto.CustomerOrderResponse;
import shawarma.customer.order.api.dto.OrderReviewRequest;
import shawarma.customer.order.api.dto.OrderReviewResponse;
import shawarma.customer.order.application.OrderCreationService;
import shawarma.customer.order.application.OrderQueryService;
import shawarma.customer.order.application.OrderReviewService;
import shawarma.shared.order.OrderType;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_CUSTOMER')")
public class OrderController {

    private final OrderCreationService creationService;
    private final OrderQueryService queryService;
    private final OrderReviewService reviewService;

    // Задача 4: оформление заказа

    @Operation(
            summary = "Оформление заказа",
            description = "Создаёт заказ из корзины текущего пользователя. " +
                    "Проверяет статус точки, доступность блюд и модификаторов, " +
                    "лимит суммы заказа. Фиксирует цены, устанавливает статус " +
                    "ACCEPTED и очищает корзину. " +
                    "Тело запроса обязательно, поддерживается только PICKUP."
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "201",
                    description = "Заказ успешно создан",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(
                                    implementation = CustomerOrderResponse.class
                            )
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Пустая корзина или некорректный запрос",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(
                                    implementation = ErrorResponse.class
                            )
                    )
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Пользователь не авторизован",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Недостаточно прав",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "409",
                    description = "Точка не принимает заказы, товар недоступен " +
                            "или превышен лимит суммы заказа",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(
                                    implementation = ErrorResponse.class
                            )
                    )
            )
    })
    @PostMapping
    public ResponseEntity<CustomerOrderResponse> createOrder(
            @AuthenticationPrincipal CustomerPrincipal customer,
            @RequestBody CreateOrderRequest request) {

        if (request.orderType() != null && request.orderType() != OrderType.PICKUP) {

            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "Поддерживается только самовывоз"
            );
        }

        Long orderId = creationService.createOrder(
                customer.userId(),
                customer.name()
        );

        var order = queryService.getOrderById(
                orderId,
                customer.userId()
        ).orElseThrow(() -> new ApiException(
                ErrorCode.RESOURCE_NOT_FOUND,
                "Созданный заказ не найден"
        ));

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(CustomerOrderResponse.from(order));
    }

    // Задача 5: все активные заказы

    @Operation(
            summary = "Получение активных заказов",
            description = "Возвращает все активные заказы текущего пользователя " +
                    "со статусами ACCEPTED, COOKING и READY. " +
                    "Статусы читаются из актуальных данных базы."
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "Список активных заказов, возможно пустой",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            array = @ArraySchema(
                                    schema = @Schema(
                                            implementation = CustomerOrderResponse.class
                                    )
                            )
                    )
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Пользователь не авторизован",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Недостаточно прав",
                    content = @Content
            )
    })
    @GetMapping("/active")
    public List<CustomerOrderResponse> getActiveOrders(
            @AuthenticationPrincipal CustomerPrincipal customer) {

        return queryService.getActiveOrders(customer.userId())
                .stream()
                .map(CustomerOrderResponse::from)
                .toList();
    }

    // Задача 5: последний созданный заказ

    @Operation(
            summary = "Получение последнего заказа",
            description = "Возвращает последний созданный заказ текущего " +
                    "пользователя независимо от его статуса. " +
                    "Если заказов нет, возвращает 204 без тела ответа."
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "Последний заказ найден",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(
                                    implementation = CustomerOrderResponse.class
                            )
                    )
            ),
            @ApiResponse(
                    responseCode = "204",
                    description = "У пользователя пока нет заказов",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Пользователь не авторизован",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Недостаточно прав",
                    content = @Content
            )
    })
    @GetMapping("/latest")
    public ResponseEntity<CustomerOrderResponse> getLatestOrder(
            @AuthenticationPrincipal CustomerPrincipal customer) {

        return queryService.getLatestOrder(customer.userId())
                .map(order -> ResponseEntity.ok(
                        CustomerOrderResponse.from(order)
                ))
                .orElseGet(() -> ResponseEntity
                        .noContent()
                        .build());
    }

    @Operation(operationId = "getCompletedOrders", summary = "Завершённые заказы клиента",
            description = "Возвращает страницу завершённых заказов текущего клиента с сохранёнными отзывами. "
                    + "Для следующей страницы передайте next_cursor в параметре cursor.")
    @ApiResponse(responseCode = "200", description = "Страница завершённых заказов", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Некорректный лимит или курсор",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "401", description = "Требуется аутентификация",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "403", description = "Требуется роль клиента",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @GetMapping("/completed")
    public CompletedOrdersResponse getCompletedOrders(
            @AuthenticationPrincipal CustomerPrincipal customer,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) String cursor) {
        return CompletedOrdersResponse.from(queryService.getCompletedOrders(customer.userId(), limit, cursor));
    }

    @Operation(operationId = "submitOrderReview", summary = "Оценить завершённый заказ",
            description = "Сохраняет один отзыв на завершённый заказ текущего клиента. "
                    + "Повтор с теми же данными возвращает ранее сохранённый отзыв.")
    @ApiResponse(responseCode = "201", description = "Отзыв сохранён", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "200", description = "Такой отзыв уже сохранён для этого заказа", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Некорректные данные запроса",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "401", description = "Требуется аутентификация",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "403", description = "Требуется роль клиента",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "404", description = "Заказ не найден",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "409", description = "Заказ нельзя оценить в текущем статусе или на него сохранён другой отзыв",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ErrorResponse.class)))
    @PostMapping("/{orderId}/review")
    public ResponseEntity<OrderReviewResponse> submitOrderReview(
            @AuthenticationPrincipal CustomerPrincipal customer,
            @PathVariable long orderId,
            @Valid @RequestBody OrderReviewRequest request) {
        var result = reviewService.submit(customer.userId(), orderId, request.getRating(), request.getComment());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(OrderReviewResponse.from(result.review()));
    }

    // Задача 5: заказ по ID

    @Operation(
            summary = "Получение заказа по идентификатору",
            description = "Возвращает заказ текущего пользователя по ID. " +
                    "Заказы других пользователей недоступны. " +
                    "Если заказ не найден или принадлежит другому " +
                    "пользователю, возвращает 404."
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "Заказ найден",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(
                                    implementation = CustomerOrderResponse.class
                            )
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Некорректный идентификатор заказа",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(
                                    implementation = ErrorResponse.class
                            )
                    )
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Пользователь не авторизован",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Недостаточно прав",
                    content = @Content
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Заказ не найден",
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(
                                    implementation = ErrorResponse.class
                            )
                    )
            )
    })
    @GetMapping("/{orderId}")
    public CustomerOrderResponse getOrderById(
            @AuthenticationPrincipal CustomerPrincipal customer,
            @PathVariable Long orderId) {

        var order = queryService.getOrderById(
                orderId,
                customer.userId()
        ).orElseThrow(() -> new ApiException(
                ErrorCode.RESOURCE_NOT_FOUND,
                "Заказ не найден"
        ));

        return CustomerOrderResponse.from(order);
    }

}
