package shawarma.business.auth.application;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import shawarma.business.auth.persistence.EmployeeRepository;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.common.security.JwtTokenIssuer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EmployeeLoginServiceTest {

	private final EmployeeRepository employees = mock(EmployeeRepository.class);
	private final PasswordEncoder passwords = mock(PasswordEncoder.class);
	private final JwtTokenIssuer tokens = mock(JwtTokenIssuer.class);
	private final EmployeeLoginService service = new EmployeeLoginService(employees, passwords, tokens);

	@ParameterizedTest
	@ValueSource(strings = {"\uD800", "\uDC00", "\uD800A", "A\uDC00", "\uD800\uD800", "\uDC00\uD800"})
	void malformedUnicodeFailsValidationBeforeDatabaseOrHashing(String password) {
		assertThatThrownBy(() -> service.login("employee", password))
				.isInstanceOfSatisfying(ApiException.class, exception ->
						assertThat(exception.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
		verifyNoInteractions(employees, passwords, tokens);
	}

	@ParameterizedTest
	@ValueSource(strings = {"a", "я", "🙂"})
	void oversizedPasswordsFailBeforePasswordVerification(String character) {
		assertThatThrownBy(() -> service.login("employee", character.repeat(65)))
				.isInstanceOf(BadCredentialsException.class);
		verifyNoInteractions(passwords, tokens);
	}

	@Test
	void unknownUsernameStillVerifiesPasswordWithArgon2idDummyHash() {
		when(employees.findByUsername("missing")).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.login("missing", "shawarma-dev"))
				.isInstanceOf(BadCredentialsException.class);
		verify(passwords).matches(eq("shawarma-dev"), startsWith("$argon2id$v=19$m=12288,t=3,p=1$"));
		verifyNoInteractions(tokens);
	}
}
