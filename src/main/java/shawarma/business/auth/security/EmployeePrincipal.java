package shawarma.business.auth.security;

import java.security.Principal;
import shawarma.business.auth.domain.EmployeeRole;

public record EmployeePrincipal(long employeeId, EmployeeRole role, long placeId, String fullName)
        implements Principal {

    @Override
    public String getName() {
        return Long.toString(employeeId);
    }
}
