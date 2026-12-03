package shawarma.business.auth.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import shawarma.business.auth.application.EmployeeView;
import shawarma.business.auth.domain.EmployeeRole;

public record EmployeeResponse(
        long id,
        @JsonProperty("place_id") long placeId,
        String username,
        @JsonProperty("full_name") String fullName,
        EmployeeRole role,
        @JsonProperty("is_active") boolean active,
        @JsonProperty("created_at") Instant createdAt) {

    public static EmployeeResponse from(EmployeeView employee) {
        return new EmployeeResponse(
                employee.id(),
                employee.placeId(),
                employee.username(),
                employee.fullName(),
                employee.role(),
                employee.active(),
                employee.createdAt());
    }
}
