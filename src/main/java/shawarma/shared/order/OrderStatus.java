package shawarma.shared.order;

public enum OrderStatus {
    // Для будущей онлайн-оплаты. В MVP заказ создаётся в ACCEPTED.
    CREATED,
    ACCEPTED,
    COOKING,
    READY,
    COMPLETED,
    CANCELLED
}
