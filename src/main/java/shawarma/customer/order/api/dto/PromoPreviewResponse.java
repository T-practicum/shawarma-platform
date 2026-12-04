package shawarma.customer.order.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

public record PromoPreviewResponse(
        @JsonProperty("subtotal_amount") BigDecimal subtotalAmount,
        @JsonProperty("discount_amount") BigDecimal discountAmount,
        @JsonProperty("total_amount") BigDecimal totalAmount) {}
