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
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import shawarma.shared.menu.MenuCategory;

@Entity(name = "BusinessMenuItem")
@Table(name = "menu_items")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MenuItemEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "place_id", nullable = false)
	private Long placeId;

	@Column(nullable = false, length = 150)
	private String name;

	@Column(columnDefinition = "text")
	private String description;

	@Column(name = "base_price", nullable = false, precision = 10, scale = 2)
	private BigDecimal basePrice;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 50)
	private MenuCategory category;

	@Column(name = "is_available", nullable = false)
	private boolean available = true;

	@Column(name = "is_archived", nullable = false)
	private boolean archived;

	@Column(name = "cooking_time", nullable = false)
	private int cookingTime;
}
