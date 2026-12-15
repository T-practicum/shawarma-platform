package shawarma.customer.order.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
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

    @PostMapping
    public ResponseEntity<CustomerOrderResponse> createOrder(
            @AuthenticationPrincipal CustomerPrincipal customer,
            @RequestBody CreateOrderRequest request,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {

        if (request.orderType() != null && request.orderType() != OrderType.PICKUP) {

            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Поддерживается только самовывоз");
        }

        Long orderId =
                creationService.createOrder(customer.userId(), customer.name(), request.promoCode(), parseKey(key));

        var order = queryService
                .getOrderById(orderId, customer.userId())
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Созданный заказ не найден"));

        return ResponseEntity.status(HttpStatus.CREATED).body(CustomerOrderResponse.from(order));
    }

    private static UUID parseKey(String key) {
        if (key == null) {
            return null;
        }
        try {
            UUID id = UUID.fromString(key);
            if (id.toString().equalsIgnoreCase(key)) {
                return id;
            }
        } catch (IllegalArgumentException ignored) {
            // UUID должен соответствовать формату заголовка.
        }
        throw new ApiException(ErrorCode.VALIDATION_ERROR, "Idempotency-Key должен быть UUID");
    }

    // Задача 5: все активные заказы

    @GetMapping("/active")
    public List<CustomerOrderResponse> getActiveOrders(@AuthenticationPrincipal CustomerPrincipal customer) {

        return queryService.getActiveOrders(customer.userId()).stream()
                .map(CustomerOrderResponse::from)
                .toList();
    }

    // Задача 5: последний созданный заказ

    @GetMapping("/latest")
    public ResponseEntity<CustomerOrderResponse> getLatestOrder(@AuthenticationPrincipal CustomerPrincipal customer) {

        return queryService
                .getLatestOrder(customer.userId())
                .map(order -> ResponseEntity.ok(CustomerOrderResponse.from(order)))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/completed")
    public CompletedOrdersResponse getCompletedOrders(
            @AuthenticationPrincipal CustomerPrincipal customer,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) String cursor) {
        return CompletedOrdersResponse.from(queryService.getCompletedOrders(customer.userId(), limit, cursor));
    }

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

    @GetMapping("/{orderId}")
    public CustomerOrderResponse getOrderById(
            @AuthenticationPrincipal CustomerPrincipal customer, @PathVariable Long orderId) {

        var order = queryService
                .getOrderById(orderId, customer.userId())
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Заказ не найден"));

        return CustomerOrderResponse.from(order);
    }
}
