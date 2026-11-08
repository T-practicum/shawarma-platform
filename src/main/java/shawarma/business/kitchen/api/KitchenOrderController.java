package shawarma.business.kitchen.api;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.kitchen.api.dto.KitchenOrderResponse;
import shawarma.business.kitchen.api.dto.OrderStatusUpdateRequest;
import shawarma.business.kitchen.application.KitchenOrderStatusService;

@RestController
@RequestMapping("/api/v1/kitchen/orders")
@RequiredArgsConstructor
public class KitchenOrderController {

	private final KitchenOrderStatusService orders;

	@PatchMapping("/{orderId}/status")
	public KitchenOrderResponse updateStatus(@PathVariable long orderId, @Valid @RequestBody OrderStatusUpdateRequest request) {
		return KitchenOrderResponse.from(orders.updateStatus(orderId, request.getStatus(),
				request.getCancellationReason(), request.getCancellationComment()));
	}
}
