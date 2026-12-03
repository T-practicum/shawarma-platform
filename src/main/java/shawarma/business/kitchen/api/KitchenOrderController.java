package shawarma.business.kitchen.api;

import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.kitchen.api.dto.KitchenOrderResponse;
import shawarma.business.kitchen.api.dto.OrderStatusUpdateRequest;
import shawarma.business.kitchen.application.KitchenOrderQueryService;
import shawarma.business.kitchen.application.KitchenOrderStatusService;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.shared.order.OrderStatus;

@RestController
@RequestMapping("/api/v1/kitchen/orders")
@RequiredArgsConstructor
public class KitchenOrderController {

    private final KitchenOrderStatusService orders;
    private final KitchenOrderQueryService queue;

    @GetMapping
    public List<KitchenOrderResponse> getQueue(
            @RequestParam("place_id") long placeId, @RequestParam(value = "status", required = false) String status) {
        return queue.getQueue(placeId, parseStatus(status)).stream()
                .map(KitchenOrderResponse::from)
                .toList();
    }

    @GetMapping("/{orderId}")
    public KitchenOrderResponse getOrder(@PathVariable long orderId) {
        return KitchenOrderResponse.from(queue.getOrder(orderId));
    }

    @PatchMapping("/{orderId}/status")
    public KitchenOrderResponse updateStatus(
            @PathVariable long orderId, @Valid @RequestBody OrderStatusUpdateRequest request) {
        return KitchenOrderResponse.from(orders.updateStatus(
                orderId, request.getStatus(), request.getCancellationReason(), request.getCancellationComment()));
    }

    private static OrderStatus parseStatus(String status) {
        if (status == null) {
            return null;
        }
        try {
            return OrderStatus.valueOf(status);
        } catch (IllegalArgumentException exception) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Неизвестный статус очереди", exception);
        }
    }
}
