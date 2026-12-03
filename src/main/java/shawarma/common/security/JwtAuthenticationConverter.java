package shawarma.common.security;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

/** По роли JWT выбирает преобразователь клиентского или бизнес-контура. */
final class JwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    /** Map<role, converter> */
    private final Map<String, JwtPrincipalConverter> convertersByRole = new HashMap<>();

    JwtAuthenticationConverter(List<JwtPrincipalConverter> converters) {
        for (var converter : converters) {
            for (String role : converter.roles()) {
                if (this.convertersByRole.putIfAbsent(role, converter) != null) {
                    throw new IllegalStateException("Для роли JWT задано несколько преобразователей: " + role);
                }
            }
        }
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        String role = JwtClaims.requiredText(jwt, "role");
        var converter = convertersByRole.get(role);
        if (converter == null) {
            throw new InvalidBearerTokenException("Неизвестная роль JWT");
        }
        return converter.convert(jwt);
    }
}
