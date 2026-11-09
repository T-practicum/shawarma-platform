package shawarma.customer.auth.security;

import java.util.List;
import java.util.Set;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;
import shawarma.common.security.JwtClaims;
import shawarma.common.security.JwtPrincipalConverter;

@Component
public class CustomerJwtPrincipalConverter implements JwtPrincipalConverter {

    @Override
    public Set<String> roles() {
        return Set.of("ROLE_CUSTOMER");
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        String role = JwtClaims.requiredText(jwt, "role");

        if (!roles().contains(role)) {
            throw new InvalidBearerTokenException("Неизвестная роль клиента");
        }

        JwtClaims.requiredText(jwt, "sub");

        var principal = new CustomerPrincipal(
                JwtClaims.requiredId(jwt, "user_id"),
                JwtClaims.requiredText(jwt, "name"));

        return UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
    }
}