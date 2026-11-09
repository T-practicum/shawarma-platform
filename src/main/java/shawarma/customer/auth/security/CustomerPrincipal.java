package shawarma.customer.auth.security;

public record CustomerPrincipal(
        long userId,
        String name) {
}