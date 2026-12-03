package shawarma.business.auth.application;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.persistence.EmployeeRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

@Component
@RequiredArgsConstructor
public class ActiveManagerAccess {

    private final PlaceAccessGuard access;
    private final EmployeeRepository employees;

    public long check(long placeId) {
        return requireManager(placeId, false);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long lock(long placeId) {
        return requireManager(placeId, true);
    }

    private long requireManager(long placeId, boolean lock) {
        access.checkAccess(placeId);
        long employeeId = access.currentEmployee().employeeId();
        var actor = (lock ? employees.findByIdForShare(employeeId) : employees.findById(employeeId))
                .filter(employee -> employee.isActive())
                .orElseThrow(() ->
                        new ApiException(ErrorCode.AUTHENTICATION_FAILED, "Учётная запись сотрудника недоступна"));
        if (actor.getRole() != EmployeeRole.MANAGER || actor.getPlaceId() != placeId) {
            throw new AccessDeniedException("Операция доступна только действующему менеджеру своей точки");
        }
        return employeeId;
    }
}
