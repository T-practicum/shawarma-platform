package shawarma.business.auth.api;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.auth.api.dto.EmployeeCreateRequest;
import shawarma.business.auth.api.dto.EmployeeResponse;
import shawarma.business.auth.api.dto.EmployeeUpdateRequest;
import shawarma.business.auth.application.EmployeeService;

@RestController
@RequestMapping("/api/v1/business/places/{placeId}/employees")
@RequiredArgsConstructor
public class StaffController {

	private final EmployeeService employees;

	@GetMapping
	public List<EmployeeResponse> list(@PathVariable long placeId) {
		return employees.list(placeId).stream().map(EmployeeResponse::from).toList();
	}

	@PostMapping
	@ApiResponse(responseCode = "201", useReturnTypeSchema = true)
	public ResponseEntity<EmployeeResponse> create(@PathVariable long placeId,
			@Valid @RequestBody EmployeeCreateRequest request) {
		var employee = employees.create(placeId, request.getUsername(), request.getPassword(),
				request.getFullName(), request.getRole());
		return ResponseEntity.created(URI.create("/api/v1/business/places/" + placeId + "/employees/" + employee.id()))
				.body(EmployeeResponse.from(employee));
	}

	@PatchMapping("/{employeeId}")
	public EmployeeResponse update(@PathVariable long placeId, @PathVariable long employeeId,
			@Valid @RequestBody EmployeeUpdateRequest request) {
		return EmployeeResponse.from(employees.update(placeId, employeeId, request.toUpdate()));
	}
}
