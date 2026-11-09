package shawarma.customer.auth.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank
        @Size(min = 2, max = 100)
        String name,

        @NotBlank
        @Pattern(regexp = "^\\+7[0-9]{10}$")
        String phone,

        @NotEmpty
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        String password) {
}