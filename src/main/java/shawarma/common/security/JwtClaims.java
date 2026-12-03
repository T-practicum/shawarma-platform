package shawarma.common.security;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

/** Читает обязательные поля JWT и отклоняет неверные типы и значения. */
public final class JwtClaims {

    private JwtClaims() {}

    public static String requiredText(Jwt jwt, String name) {
        Object value = jwt.getClaims().get(name);
        if (value instanceof String text && !text.isBlank()) {
            return text;
        }
        throw new InvalidBearerTokenException("Некорректные claims JWT");
    }

    public static long requiredId(Jwt jwt, String name) {
        Object value = jwt.getClaims().get(name);
        if ((value instanceof Long || value instanceof Integer) && ((Number) value).longValue() > 0) {
            return ((Number) value).longValue();
        }
        throw new InvalidBearerTokenException("Некорректные claims JWT");
    }
}
