package shawarma.business.auth.application;

import java.time.Instant;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.persistence.EmployeeEntity;

public record EmployeeView(
        long id, long placeId, String username, String fullName, EmployeeRole role, boolean active, Instant createdAt) {

    public static EmployeeView from(EmployeeEntity employee) {
        return new EmployeeView(
                employee.getId(),
                employee.getPlaceId(),
                employee.getUsername(),
                employee.getFullName(),
                employee.getRole(),
                employee.isActive(),
                employee.getCreatedAt());
    }
}
