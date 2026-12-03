package shawarma.shared.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import shawarma.shared.menu.ModifierType;

class OrderSnapshotsTest {

    @Test
    void orderItemKeepsAnImmutableCopyOfModifiers() {
        var modifier = new ModifierSnapshot(ModifierType.ADDON, "Cheese", new BigDecimal("0.10"));
        var modifiers = new ArrayList<>(List.of(modifier));
        var snapshot =
                new OrderItemSnapshot(1L, "Shawarma", new BigDecimal("100.00"), 1, new BigDecimal("100.10"), modifiers);

        modifiers.clear();

        assertEquals(List.of(modifier), snapshot.modifiersSnapshot());
        assertThrows(
                UnsupportedOperationException.class,
                () -> snapshot.modifiersSnapshot().clear());
    }
}
