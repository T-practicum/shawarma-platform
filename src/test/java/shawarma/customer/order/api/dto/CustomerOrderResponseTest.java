
package shawarma.customer.order.api.dto;

import org.junit.jupiter.api.Test;
import shawarma.customer.order.application.CustomerOrderView;
import shawarma.shared.order.OrderItemSnapshot;
import shawarma.shared.order.OrderStatus;
import shawarma.shared.order.OrderType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CustomerOrderResponseTest {

    @Test
    void convertsOrderViewToResponse() {
        OrderItemSnapshot item = new OrderItemSnapshot(
                5L,
                "Шаурма",
                new BigDecimal("250.00"),
                2,
                new BigDecimal("500.00"),
                null
        );

        CustomerOrderView view = new CustomerOrderView(
                10L,
                1L,
                OrderStatus.COOKING,
                OrderType.PICKUP,
                "Иван",
                new BigDecimal("500.00"),
                new BigDecimal("0.00"),
                null,
                null,
                Instant.parse("2026-11-08T12:00:00Z"),
                Instant.parse("2026-11-08T12:05:00Z"),
                null,
                null,
                null,
                null,
                List.of(item)
        );

        CustomerOrderResponse response =
                CustomerOrderResponse.from(view);

        assertThat(response.orderId()).isEqualTo(10L);
        assertThat(response.placeId()).isEqualTo(1L);
        assertThat(response.status()).isEqualTo(OrderStatus.COOKING);
        assertThat(response.customerName()).isEqualTo("Иван");
        assertThat(response.totalAmount())
                .isEqualByComparingTo("500.00");

        assertThat(response.items()).hasSize(1);
        assertThat(response.items().get(0).dishName())
                .isEqualTo("Шаурма");
        assertThat(response.items().get(0).quantity())
                .isEqualTo(2);
    }

    @Test
    void preservesEmptyItems() {
        CustomerOrderView view = new CustomerOrderView(
                10L,
                1L,
                OrderStatus.ACCEPTED,
                OrderType.PICKUP,
                "Иван",
                new BigDecimal("280.00"),
                new BigDecimal("20.00"),
                null,
                null,
                Instant.parse("2026-11-08T12:00:00Z"),
                null,
                null,
                null,
                null,
                null,
                List.of()
        );

        CustomerOrderResponse response =
                CustomerOrderResponse.from(view);

        assertThat(response.items()).isEmpty();
        assertThat(response.subtotalAmount()).isEqualByComparingTo("300.00");
        assertThat(response.discountAmount()).isEqualByComparingTo("20.00");
        assertThat(response.cancellationReason()).isNull();
        assertThat(response.cancelledAt()).isNull();
    }
}
