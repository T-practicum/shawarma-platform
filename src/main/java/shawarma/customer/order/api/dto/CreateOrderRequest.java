package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import shawarma.shared.order.OrderType;

public record CreateOrderRequest(@JsonProperty("order_type") OrderType orderType) {
}
