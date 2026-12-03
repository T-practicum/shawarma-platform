package shawarma.business.admin.api;

import jakarta.validation.Valid;
import java.net.URI;
import java.time.LocalTime;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shawarma.business.admin.api.dto.ManagerCreateRequest;
import shawarma.business.admin.api.dto.PlaceCreateRequest;
import shawarma.business.auth.api.dto.EmployeeResponse;
import shawarma.business.auth.application.EmployeeService;
import shawarma.business.place.api.dto.PlaceResponse;
import shawarma.business.place.application.PlaceService;

@RestController
@RequestMapping("/api/v1/admin/places")
@RequiredArgsConstructor
public class AdminController {

    private final PlaceService places;
    private final EmployeeService employees;

    @PostMapping
    public ResponseEntity<PlaceResponse> createPlace(@Valid @RequestBody PlaceCreateRequest request) {
        var place = places.createAsAdmin(
                request.name(),
                request.address(),
                LocalTime.parse(request.openingTime()),
                LocalTime.parse(request.closingTime()));
        return ResponseEntity.created(URI.create("/api/v1/business/places/" + place.id()))
                .body(PlaceResponse.from(place));
    }

    @PostMapping("/{placeId}/managers")
    @ResponseStatus(HttpStatus.CREATED)
    public EmployeeResponse createManager(
            @PathVariable long placeId, @Valid @RequestBody ManagerCreateRequest request) {
        return EmployeeResponse.from(employees.createManagerAsAdmin(
                placeId, request.getUsername(), request.getPassword(), request.getFullName()));
    }
}
