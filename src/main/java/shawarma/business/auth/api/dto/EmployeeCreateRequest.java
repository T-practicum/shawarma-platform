package shawarma.business.auth.api.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import shawarma.business.auth.domain.EmployeeRole;

@Getter
public class EmployeeCreateRequest {

    @NotNull
    private String username;

    @NotNull
    private String password;

    @NotNull
    @JsonProperty("full_name")
    private String fullName;

    @NotNull
    private EmployeeRole role;

    @JsonSetter("username")
    public void setUsername(Object value) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException("username должен быть строкой");
        }
        username = text;
    }

    @JsonSetter("password")
    public void setPassword(Object value) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException("password должен быть строкой");
        }
        password = text;
    }

    @JsonSetter("full_name")
    public void setFullName(Object value) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException("full_name должен быть строкой");
        }
        fullName = text;
    }

    @JsonSetter("role")
    public void setRole(Object value) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException("role должен быть строкой");
        }
        role = EmployeeRole.valueOf(text);
    }

    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Неизвестное поле сотрудника: " + name);
    }
}
