package shawarma.business.auth.api.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

public record EmployeeLoginRequest(
		@NotEmpty @Size(max = 50) String username,
		@NotEmpty String password) {
}
