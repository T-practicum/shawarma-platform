package shawarma.common.security;

import java.util.Set;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;

/** Преобразует проверенный JWT в principal своего контура. */
public interface JwtPrincipalConverter {

    Set<String> roles();

    AbstractAuthenticationToken convert(Jwt jwt);
}
