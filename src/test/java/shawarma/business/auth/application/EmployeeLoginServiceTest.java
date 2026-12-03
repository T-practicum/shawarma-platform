package shawarma.business.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import shawarma.business.auth.domain.EmployeeRole;
import shawarma.business.auth.persistence.EmployeeEntity;
import shawarma.business.auth.persistence.EmployeeRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.metrics.BusinessMetrics;
import shawarma.common.security.JwtTokenIssuer;

class EmployeeLoginServiceTest {

    private static final String EMPLOYEE_USERNAME = "employee";

    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    private final JwtTokenIssuer tokens = mock(JwtTokenIssuer.class);
    private final BusinessMetrics metrics = new BusinessMetrics(new SimpleMeterRegistry());
    private final EmployeeLoginService service = new EmployeeLoginService(employees, passwords, tokens, metrics);

    @ParameterizedTest
    @ValueSource(strings = {"\uD800", "\uDC00", "\uD800A", "A\uDC00", "\uD800\uD800", "\uDC00\uD800"})
    void malformedUnicodeFailsValidationBeforeDatabaseOrHashing(String password) {
        assertThatThrownBy(() -> service.login(EMPLOYEE_USERNAME, password))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verifyNoInteractions(employees, passwords, tokens);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "я", "🙂"})
    void oversizedPasswordsFailBeforePasswordVerification(String character) {
        assertThatThrownBy(() -> service.login(EMPLOYEE_USERNAME, character.repeat(65)))
                .isInstanceOf(BadCredentialsException.class);
        verifyNoInteractions(employees, passwords, tokens);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\uD800", "\uDC00", "name\uD800", "\uDC00name", "name\0", "\0name"})
    void invalidUsernameFailsBeforeDatabaseOrHashing(String username) {
        assertThatThrownBy(() -> service.login(username, "password"))
                .isInstanceOfSatisfying(
                        ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verifyNoInteractions(employees, passwords, tokens);
    }

    @Test
    void unknownUsernameStillVerifiesPasswordWithArgon2idDummyHash() {
        when(employees.findByUsername("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.login("missing", "shawarma-dev")).isInstanceOf(BadCredentialsException.class);
        verify(passwords).matches(eq("shawarma-dev"), startsWith("$argon2id$v=19$m=12288,t=3,p=1$"));
        verifyNoInteractions(tokens);
    }

    @ParameterizedTest
    @EnumSource(EmployeeRole.class)
    void successfulLoginAcceptsExactUnicodeLimitAndIssuesStoredEmployeeClaims(EmployeeRole role) {
        var employee = mock(EmployeeEntity.class);
        when(employees.findByUsername(EMPLOYEE_USERNAME)).thenReturn(Optional.of(employee));
        when(employee.getPasswordHash()).thenReturn("stored-hash");
        when(employee.isActive()).thenReturn(true);
        when(employee.getId()).thenReturn(10L);
        when(employee.getUsername()).thenReturn(EMPLOYEE_USERNAME);
        when(employee.getRole()).thenReturn(role);
        when(employee.getPlaceId()).thenReturn(1L);
        when(employee.getFullName()).thenReturn("Сотрудник");
        String password = "🙂".repeat(64);
        when(passwords.matches(password, "stored-hash")).thenReturn(true);
        var claims = Map.<String, Object>of(
                "employee_id", 10L, "role", role.name(), "place_id", 1L, "full_name", "Сотрудник");
        when(tokens.issue(EMPLOYEE_USERNAME, claims)).thenReturn("jwt");

        assertThat(service.login(EMPLOYEE_USERNAME, password)).isEqualTo("jwt");
        verify(tokens).issue(EMPLOYEE_USERNAME, claims);
    }

    @ParameterizedTest
    @CsvSource({"false,true", "true,false", "false,false"})
    void inactiveEmployeeOrWrongPasswordNeverReceivesToken(boolean active, boolean matches) {
        var employee = mock(EmployeeEntity.class);
        when(employees.findByUsername(EMPLOYEE_USERNAME)).thenReturn(Optional.of(employee));
        when(employee.getPasswordHash()).thenReturn("stored-hash");
        when(employee.isActive()).thenReturn(active);
        when(passwords.matches("password", "stored-hash")).thenReturn(matches);

        assertThatThrownBy(() -> service.login(EMPLOYEE_USERNAME, "password"))
                .isInstanceOf(BadCredentialsException.class);
        verify(passwords).matches("password", "stored-hash");
        verifyNoInteractions(tokens);
    }
}
