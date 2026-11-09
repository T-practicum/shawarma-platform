package shawarma.customer.auth.persistence;

public record CustomerAccount(
        long id,
        String phone,
        String passwordHash,
        String name) {
}