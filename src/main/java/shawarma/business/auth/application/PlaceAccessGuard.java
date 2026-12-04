package shawarma.business.auth.application;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import shawarma.business.auth.security.EmployeePrincipal;

@Component
public class PlaceAccessGuard {

    /** Передаём точку запроса, а для ресурса - его точку из БД. */
    @PreAuthorize("hasAnyRole('COOK', 'MANAGER')")
    public void checkAccess(long placeId) {
        if (currentPlaceId() != placeId) {
            throw new AccessDeniedException("Доступ к чужой точке запрещён");
        }
    }

    /** Точка из проверенного principal; позволяет сразу ограничить запрос к ресурсу. */
    @PreAuthorize("hasAnyRole('COOK', 'MANAGER')")
    public long currentPlaceId() {
        return currentEmployee().placeId();
    }

    @PreAuthorize("hasAnyRole('COOK', 'MANAGER')")
    public EmployeePrincipal currentEmployee() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof EmployeePrincipal employee)) {
            throw new AccessDeniedException("Доступ разрешён только сотруднику точки");
        }
        return employee;
    }
}
