package shawarma.business.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import shawarma.business.auth.domain.EmployeeRole;

class EmployeeJwtPrincipalConverterTest {

    private final EmployeeJwtPrincipalConverter converter = new EmployeeJwtPrincipalConverter();

    @ParameterizedTest
    @EnumSource(EmployeeRole.class)
    void validEmployeeClaimsProduceCompletePrincipalAndRole(EmployeeRole role) {
        var claims = claims();
        claims.put("role", role.name());

        var authentication = converter.convert(jwt(claims));

        assertThat(authentication.getPrincipal()).isEqualTo(new EmployeePrincipal(1L, role, 2L, "Повар"));
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getAuthorities())
                .extracting(authority -> authority.getAuthority())
                .containsExactly("ROLE_" + role.name());
    }

    @Test
    void invalidEmployeeClaimsAreRejected() {
        var invalid = Map.of("role", "ADMIN", "employee_id", "1", "place_id", 1.5, "full_name", "", "sub", "");
        for (var entry : invalid.entrySet()) {
            var claims = claims();
            claims.put(entry.getKey(), entry.getValue());
            assertThatThrownBy(() -> converter.convert(jwt(claims)))
                    .as(entry.getKey())
                    .isInstanceOf(InvalidBearerTokenException.class);
        }
    }

    @Test
    void whitespaceInNonEmptyUsernameAndNameIsPreserved() {
        var claims = claims();
        claims.put("sub", " \t ");
        claims.put("full_name", " \t ");
        var authentication = converter.convert(jwt(claims));
        assertThat(authentication.getPrincipal()).isEqualTo(new EmployeePrincipal(1L, EmployeeRole.COOK, 2L, " \t "));
        assertThat(authentication.isAuthenticated()).isTrue();
    }

    @Test
    void requiredEmployeeClaimsCannotBeOmitted() {
        for (String missing : List.of("employee_id", "place_id", "role", "full_name", "sub")) {
            var claims = claims();
            claims.remove(missing);
            assertThatThrownBy(() -> converter.convert(jwt(claims)))
                    .as(missing)
                    .isInstanceOf(InvalidBearerTokenException.class);
        }
    }

    @ParameterizedTest
    @CsvSource({"employee_id,0", "employee_id,-1", "place_id,0", "place_id,-1"})
    void nonPositiveEmployeeOrPlaceIdIsRejected(String name, long id) {
        var claims = claims();
        claims.put(name, id);

        assertThatThrownBy(() -> converter.convert(jwt(claims))).isInstanceOf(InvalidBearerTokenException.class);
    }

    private Map<String, Object> claims() {
        return new HashMap<>(
                Map.of("sub", "cook", "employee_id", 1L, "role", "COOK", "place_id", 2L, "full_name", "Повар"));
    }

    private Jwt jwt(Map<String, Object> claims) {
        return Jwt.withTokenValue("test")
                .header("alg", "HS256")
                .claims(values -> values.putAll(claims))
                .build();
    }
}
