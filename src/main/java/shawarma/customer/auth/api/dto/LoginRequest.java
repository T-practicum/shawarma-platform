package shawarma.customer.auth.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank
        @Size(max = 20)
        String phone,

        @NotEmpty
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        String password) {
}