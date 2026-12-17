package shawarma.shared.order;

import java.util.List;

public enum OrderStatus {
    // Для будущей онлайн-оплаты. В MVP заказ создаётся в ACCEPTED.
    CREATED,
    ACCEPTED,
    COOKING,
    READY,
    COMPLETED,
    CANCELLED;

    public static final List<OrderStatus> ACTIVE = List.of(ACCEPTED, COOKING, READY);
}
