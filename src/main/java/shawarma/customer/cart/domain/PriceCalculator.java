package shawarma.customer.cart.domain;

import java.math.BigDecimal;
import java.util.List;

public class PriceCalculator {

    private static final BigDecimal MAX_AMOUNT =
            new BigDecimal("99999999.99");

    public BigDecimal subtotal(
            BigDecimal basePrice,
            List<BigDecimal> modifierPrices,
            int quantity) {

        BigDecimal unitPrice = basePrice;

        for (var price : modifierPrices) {
            unitPrice = unitPrice.add(price);
        }

        return unitPrice
                .multiply(BigDecimal.valueOf(quantity))
                .setScale(2);
    }

    public boolean exceedsLimit(BigDecimal amount) {
        return amount != null && amount.compareTo(MAX_AMOUNT) > 0;
    }
}