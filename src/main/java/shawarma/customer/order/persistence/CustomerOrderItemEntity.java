package shawarma.customer.order.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import shawarma.shared.order.ModifierSnapshot;
import shawarma.shared.order.OrderItemSnapshot;

import java.math.BigDecimal;
import java.util.List;

@Entity(name = "CustomerOrderItem")
@Table(name = "order_items")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Immutable
public class CustomerOrderItemEntity {

    @Id
    private Long id;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "menu_item_id")
    private Long menuItemId;

    @Column(name = "dish_name", nullable = false, length = 150)
    private String dishName;

    @Column(name = "base_price", nullable = false,
            precision = 10, scale = 2)
    private BigDecimal basePrice;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal subtotal;

    @Getter(AccessLevel.NONE)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "modifiers_snapshot", columnDefinition = "jsonb")
    private List<ModifierSnapshot> modifiersSnapshot;

    public List<ModifierSnapshot> getModifiersSnapshot() {
        return modifiersSnapshot == null
                ? null
                : List.copyOf(modifiersSnapshot);
    }

    public OrderItemSnapshot toSnapshot() {
        return new OrderItemSnapshot(
                menuItemId,
                dishName,
                basePrice,
                quantity,
                subtotal,
                modifiersSnapshot
        );
    }
}
