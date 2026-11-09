
package shawarma.customer.order.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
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
import org.springframework.web.bind.annotation.RestController;

import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.error.ErrorResponse;
import shawarma.customer.auth.security.CustomerPrincipal;
import shawarma.customer.order.api.dto.CustomerOrderResponse;
import shawarma.customer.order.application.OrderCreationService;
import shawarma.customer.order.application.OrderQueryService;
import shawarma.shared.order.OrderType;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_CUSTOMER')")
public class OrderController {

    private final OrderCreationService creationService;
    private final OrderQueryService queryService;

    // Задача 4: оформление заказа

    @Operation(
            summary = "Оформление заказа",
            description = "Создаёт заказ из корзины текущего пользователя. " +
                    "Проверяет статус точки, доступность блюд и модификаторов, " +
                    "лимит суммы заказа. Фиксирует цены, устанавливает статус " +
                    "ACCEPTED и очищает корзину. " +
                    "Тело запроса необязательно, поддерживается только PICKUP."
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
            @RequestBody(required = false) CreateOrderRequest request) {

        if (request != null &&
                request.orderType() != null &&
                request.orderType() != OrderType.PICKUP) {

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

    public record CreateOrderRequest(
            @JsonProperty("order_type") OrderType orderType
    ) {
    }
}
