package shawarma.shared.order;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import shawarma.shared.menu.ModifierType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderSnapshotsTest {

	@Test
	void orderItemKeepsAnImmutableCopyOfModifiers() {
		var modifier = new ModifierSnapshot(ModifierType.ADDON, "Cheese", new BigDecimal("0.10"));
		var modifiers = new ArrayList<>(List.of(modifier));
		var snapshot = new OrderItemSnapshot(1L, "Shawarma", new BigDecimal("100.00"),
				1, new BigDecimal("100.10"), modifiers);

		modifiers.clear();

		assertEquals(List.of(modifier), snapshot.modifiersSnapshot());
		assertThrows(UnsupportedOperationException.class, () -> snapshot.modifiersSnapshot().clear());
	}

	@ParameterizedTest
	@ValueSource(strings = {"0.10", "99999999.99"})
	void modifierJsonPreservesDecimalPricesAsNumbers(String price) {
		var snapshots = List.of(new ModifierSnapshot(ModifierType.ADDON, "Cheese", new BigDecimal(price)));

		String json = JsonMapper.builder().build().writeValueAsString(snapshots);
		List<ModifierSnapshot> restored = JsonMapper.builder().build()
				.readValue(json, new TypeReference<List<ModifierSnapshot>>() {});

		assertTrue(json.contains("\"price\":" + price));
		assertEquals(snapshots, restored);
	}
}
