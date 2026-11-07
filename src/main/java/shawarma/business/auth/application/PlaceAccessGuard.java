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
		var authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication == null || !(authentication.getPrincipal() instanceof EmployeePrincipal employee)
				|| employee.placeId() != placeId) {
			throw new AccessDeniedException("Доступ к чужой точке запрещён");
		}
	}
}
