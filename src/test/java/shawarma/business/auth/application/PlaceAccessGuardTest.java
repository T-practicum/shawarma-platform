package shawarma.business.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.security.EmployeePrincipal;

class PlaceAccessGuardTest {

    private final PlaceAccessGuard guard = new PlaceAccessGuard();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void employeeCanAccessOnlyPlaceFromPrincipal() {
        var principal = new EmployeePrincipal(10, EmployeeRole.COOK, 1, "Сотрудник");
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        principal, null, List.of(new SimpleGrantedAuthority("ROLE_COOK"))));
        assertThat(guard.currentPlaceId()).isEqualTo(1L);
        assertThatCode(() -> guard.checkAccess(1)).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.checkAccess(2)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void missingAuthenticationCannotAccessPlace() {
        SecurityContextHolder.clearContext();
        assertThatThrownBy(guard::currentPlaceId).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> guard.checkAccess(1)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void employeeAuthorityWithoutEmployeePrincipalCannotAccessPlace() {
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        "customer", null, List.of(new SimpleGrantedAuthority("ROLE_MANAGER"))));
        assertThatThrownBy(guard::currentPlaceId).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> guard.checkAccess(1)).isInstanceOf(AccessDeniedException.class);
    }
}
