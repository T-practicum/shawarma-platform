package shawarma.customer.auth.application;

import java.time.Instant;

public record RegisteredCustomer(
        long userId,
        String name,
        String phone,
        Instant createdAt) {
}