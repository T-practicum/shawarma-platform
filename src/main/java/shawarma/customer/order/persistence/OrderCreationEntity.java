
package shawarma.customer.order.persistence;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import shawarma.shared.order.OrderStatus;
import shawarma.shared.order.OrderType;

@Entity(name = "OrderCreation")
@Table(name = "orders")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderCreationEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "customer_name", nullable = false, length = 100)
    private String customerName;

    @Column(name = "place_id", nullable = false)
    private Long placeId;

    @Column(name = "total_amount", nullable = false,
            precision = 10, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "discount_amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal discountAmount;

    @Column(name = "promo_code_id")
    private Long promoCodeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private OrderStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_type", nullable = false, length = 20)
    private OrderType orderType;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public OrderCreationEntity(
            Long userId,
            String customerName,
            Long placeId,
            BigDecimal totalAmount,
            BigDecimal discountAmount,
            Long promoCodeId,
            Instant createdAt) {

        this.userId = userId;
        this.customerName = customerName;
        this.placeId = placeId;
        this.totalAmount = totalAmount;
        this.discountAmount = discountAmount;
        this.promoCodeId = promoCodeId;
        this.status = OrderStatus.ACCEPTED;
        this.orderType = OrderType.PICKUP;
        this.createdAt = Objects.requireNonNull(
                createdAt, "createdAt не должен быть null"
        );
    }
}
