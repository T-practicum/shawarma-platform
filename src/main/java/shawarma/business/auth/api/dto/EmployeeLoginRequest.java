package shawarma.business.auth.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotEmpty;

public record EmployeeLoginRequest(
        @NotEmpty String username, @NotEmpty String password) {

    @JsonIgnore
    @AssertTrue(message = "Логин должен содержать не более 50 символов")
    public boolean isUsernameWithinLengthLimit() {
        return username == null || username.codePointCount(0, username.length()) <= 50;
    }
}
