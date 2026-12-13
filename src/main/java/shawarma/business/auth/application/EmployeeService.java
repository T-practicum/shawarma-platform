package shawarma.business.auth.application;

import static shawarma.common.security.AdminSecurityConfiguration.REQUIRE_ADMIN;

import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.persistence.EmployeeEntity;
import shawarma.business.auth.persistence.EmployeeInsertRepository;
import shawarma.business.auth.persistence.EmployeeRepository;
import shawarma.business.auth.security.EmployeePrincipal;
import shawarma.business.place.application.PlaceQueryService;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.security.session.RefreshSessionService;
import shawarma.common.validation.TextValidation;

@Service
@RequiredArgsConstructor
@Transactional
public class EmployeeService {

    private static final int MAX_USERNAME_LENGTH = 50;
    private static final int MAX_FULL_NAME_LENGTH = 100;

    private final PlaceAccessGuard access;
    private final PlaceQueryService places;
    private final EmployeeRepository employees;
    private final EmployeeInsertRepository inserts;
    private final PasswordEncoder passwords;
    private final RefreshSessionService sessions;
    private final Clock clock;

    public record EmployeeUpdate(String fullName, EmployeeRole role, Boolean active, String password) {}

    @PreAuthorize("hasAnyRole('COOK', 'MANAGER')")
    @Transactional(readOnly = true)
    public EmployeeView current() {
        var employee = employees.findById(currentEmployeeId()).orElse(null);
        checkActive(employee);
        return EmployeeView.from(employee);
    }

    @PreAuthorize("hasRole('MANAGER')")
    public List<EmployeeView> list(long placeId) {
        lockForManagement(placeId, currentEmployeeId());
        return employees.findAllByPlaceIdOrderByIdAsc(placeId).stream()
                .map(EmployeeView::from)
                .toList();
    }

    @PreAuthorize("hasRole('MANAGER')")
    public EmployeeView create(long placeId, String username, String password, String fullName, EmployeeRole role) {
        lockForManagement(placeId, currentEmployeeId());
        TextValidation.validateDatabaseText(username, MAX_USERNAME_LENGTH);
        TextValidation.validateDatabaseText(fullName, MAX_FULL_NAME_LENGTH);
        if (role == null) {
            throw invalid("Укажите роль сотрудника");
        }
        return insertEmployee(placeId, username, password, fullName, role);
    }

    // Проверка существования точки завершается до Argon2id. Вставка выполняется одним SQL-запросом.
    @PreAuthorize(REQUIRE_ADMIN)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public EmployeeView createManagerAsAdmin(long placeId, String username, String password, String fullName) {
        places.requireExists(placeId);
        TextValidation.validateNonBlankDatabaseText(username, MAX_USERNAME_LENGTH);
        TextValidation.validateNonBlankDatabaseText(fullName, MAX_FULL_NAME_LENGTH);
        return insertEmployee(placeId, username, password, fullName, EmployeeRole.MANAGER);
    }

    @PreAuthorize("hasRole('MANAGER')")
    public EmployeeView update(long placeId, long employeeId, EmployeeUpdate update) {
        var locked = lockForManagement(placeId, employeeId);
        var employee = locked.stream()
                .filter(item -> item.getId() == employeeId)
                .findFirst()
                .orElseThrow(() -> {
                    employees.findPlaceId(employeeId).ifPresent(access::checkAccess);
                    return new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Сотрудник не найден");
                });
        if (update.fullName() == null
                && update.role() == null
                && update.active() == null
                && update.password() == null) {
            throw invalid("Передайте хотя бы одно поле сотрудника");
        }
        String fullName = update.fullName() != null ? update.fullName() : employee.getFullName();
        EmployeeRole role = update.role() != null ? update.role() : employee.getRole();
        boolean active = update.active() != null ? update.active() : employee.isActive();
        TextValidation.validateDatabaseText(fullName, MAX_FULL_NAME_LENGTH);
        if (update.password() != null) {
            validatePassword(update.password());
        }
        if (employeeId == currentEmployeeId() && (!active || role != EmployeeRole.MANAGER)) {
            throw new ApiException(
                    ErrorCode.EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED, "Нельзя отключить себя или понизить собственную роль");
        }
        boolean revokeSessions =
                update.password() != null || role != employee.getRole() || active != employee.isActive();
        String passwordHash =
                update.password() != null ? passwords.encode(update.password()) : employee.getPasswordHash();
        employee.update(fullName, role, active, passwordHash);
        if (revokeSessions) {
            sessions.revokeEmployee(employeeId);
        }
        return EmployeeView.from(employee);
    }

    private EmployeeView insertEmployee(
            long placeId, String username, String password, String fullName, EmployeeRole role) {
        validatePassword(password);
        String passwordHash = passwords.encode(password);
        var now = clock.instant();
        long id = inserts.insert(placeId, username, passwordHash, fullName, role, now)
                .orElseThrow(() -> new ApiException(
                        ErrorCode.EMPLOYEE_USERNAME_ALREADY_REGISTERED, "Этот логин сотрудника уже зарегистрирован"));
        return new EmployeeView(id, placeId, username, fullName, role, true, now);
    }

    private List<EmployeeEntity> lockForManagement(long placeId, long employeeId) {
        access.checkAccess(placeId);
        long actorId = currentEmployeeId();
        // Единый порядок блокировок защищает от взаимного редактирования двух менеджеров.
        var locked = employees.lockForManagement(actorId, placeId, employeeId);
        var actor = locked.stream()
                .filter(employee -> employee.getId() == actorId)
                .findFirst()
                .orElse(null);
        checkActive(actor);
        if (actor.getRole() != EmployeeRole.MANAGER || actor.getPlaceId() != placeId) {
            throw new AccessDeniedException("Управление персоналом доступно только менеджеру своей точки");
        }
        places.get(placeId);
        return locked;
    }

    private static long currentEmployeeId() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof EmployeePrincipal employee)) {
            throw new AccessDeniedException("Доступ разрешён только сотруднику точки");
        }
        return employee.employeeId();
    }

    private static void checkActive(EmployeeEntity employee) {
        if (employee == null || !employee.isActive()) {
            throw new ApiException(ErrorCode.AUTHENTICATION_FAILED, "Учётная запись сотрудника недоступна");
        }
    }

    private static void validatePassword(String password) {
        TextValidation.validateUnicode(password);
        TextValidation.validateLength(password, 64);
    }

    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.VALIDATION_ERROR, message);
    }
}
