package shawarma.business.menu.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;
import shawarma.shared.menu.ModifierType;

@Entity(name = "BusinessModifier")
@Table(name = "modifiers")
@Getter
public class ModifierEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "menu_item_id", nullable = false)
    private Long menuItemId;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal price;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ModifierType type;

    @Column(name = "is_available", nullable = false)
    @Setter
    private boolean available;

    protected ModifierEntity() {
        available = true;
    }

    public ModifierEntity(long menuItemId, String name, BigDecimal price, ModifierType type, boolean available) {
        this.menuItemId = menuItemId;
        this.available = available;
        setDetails(name, price, type);
    }

    public void update(String name, BigDecimal price, ModifierType type) {
        setDetails(name, price, type);
    }

    private void setDetails(String name, BigDecimal price, ModifierType type) {
        this.name = name;
        this.price = price;
        this.type = type;
    }
}
