package shawarma.customer.order.api.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonProperty;

public record PromoPreviewResponse(@JsonProperty("subtotal_amount") BigDecimal subtotalAmount,
                                   @JsonProperty("discount_amount") BigDecimal discountAmount,
                                   @JsonProperty("total_amount") BigDecimal totalAmount) {}
