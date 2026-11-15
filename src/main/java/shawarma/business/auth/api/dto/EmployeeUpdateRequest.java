package shawarma.business.auth.api.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import shawarma.business.auth.application.EmployeeService.EmployeeUpdate;
import shawarma.business.auth.domain.EmployeeRole;

@Schema(minProperties = 1, additionalProperties = Schema.AdditionalPropertiesValue.FALSE,
		description = "Хотя бы одно поле. Пропущенные поля сохраняются; null запрещён.")
public class EmployeeUpdateRequest {

	private String fullName;
	private EmployeeRole role;
	private Boolean active;
	private String password;

	@JsonSetter("full_name")
	@Schema(type = "string", minLength = 1, maxLength = 100)
	public void setFullName(Object value) {
		if (!(value instanceof String text)) {
			throw new IllegalArgumentException("full_name должен быть строкой");
		}
		fullName = text;
	}

	@JsonSetter("role")
	@Schema(implementation = EmployeeRole.class)
	public void setRole(Object value) {
		if (!(value instanceof String text)) {
			throw new IllegalArgumentException("role должен быть строкой");
		}
		role = EmployeeRole.valueOf(text);
	}

	@JsonSetter("is_active")
	@Schema(implementation = Boolean.class)
	public void setActive(Object value) {
		if (!(value instanceof Boolean flag)) {
			throw new IllegalArgumentException("is_active должен быть логическим значением");
		}
		active = flag;
	}

	@JsonSetter("password")
	@Schema(type = "string", minLength = 1, maxLength = 64, format = "password", accessMode = Schema.AccessMode.WRITE_ONLY)
	public void setPassword(Object value) {
		if (!(value instanceof String text)) {
			throw new IllegalArgumentException("password должен быть строкой");
		}
		password = text;
	}

	@JsonAnySetter
	public void rejectUnknownField(String name, Object value) {
		throw new IllegalArgumentException("Неизвестное поле сотрудника: " + name);
	}

	@JsonIgnore
	@AssertTrue(message = "Передайте хотя бы одно поле сотрудника")
	public boolean isNotEmpty() {
		return fullName != null || role != null || active != null || password != null;
	}

	public EmployeeUpdate toUpdate() {
		return new EmployeeUpdate(fullName, role, active, password);
	}
}
