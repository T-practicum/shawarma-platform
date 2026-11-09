package shawarma.customer.order.persistence;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import shawarma.shared.order.ModifierSnapshot;

import java.math.BigDecimal;
import java.util.List;

@Entity(name = "OrderCreationItem")
@Table(name = "order_items")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderCreationItemEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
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

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "modifiers_snapshot", columnDefinition = "jsonb")
    private List<ModifierSnapshot> modifiersSnapshot;

    public OrderCreationItemEntity(
            Long orderId,
            Long menuItemId,
            String dishName,
            BigDecimal basePrice,
            int quantity,
            BigDecimal subtotal,
            List<ModifierSnapshot> modifiersSnapshot) {

        this.orderId = orderId;
        this.menuItemId = menuItemId;
        this.dishName = dishName;
        this.basePrice = basePrice;
        this.quantity = quantity;
        this.subtotal = subtotal;
        this.modifiersSnapshot = modifiersSnapshot == null
                ? null
                : List.copyOf(modifiersSnapshot);
    }
}
