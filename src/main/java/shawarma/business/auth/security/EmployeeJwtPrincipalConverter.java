package shawarma.business.auth.security;

import java.util.List;
import java.util.Set;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.common.security.JwtClaims;
import shawarma.common.security.JwtPrincipalConverter;

@Component
public class EmployeeJwtPrincipalConverter implements JwtPrincipalConverter {

    @Override
    public Set<String> roles() {
        return Set.of("COOK", "MANAGER");
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        String role = JwtClaims.requiredText(jwt, "role");
        if (!roles().contains(role)) {
            throw new InvalidBearerTokenException("Неизвестная роль сотрудника");
        }
        requiredEmployeeText(jwt, "sub");
        var principal = new EmployeePrincipal(
                JwtClaims.requiredId(jwt, "employee_id"),
                EmployeeRole.valueOf(role),
                JwtClaims.requiredId(jwt, "place_id"),
                requiredEmployeeText(jwt, "full_name"));
        return UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    }

    // Контракт сотрудника допускает пробелы в непустых логине и имени.
    private static String requiredEmployeeText(Jwt jwt, String name) {
        Object value = jwt.getClaims().get(name);
        if (value instanceof String text && !text.isEmpty()) {
            return text;
        }
        throw new InvalidBearerTokenException("Некорректные claims сотрудника");
    }
}
