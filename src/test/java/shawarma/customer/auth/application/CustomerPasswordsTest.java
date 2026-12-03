package shawarma.customer.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

class CustomerPasswordsTest {

    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final CustomerPasswords passwords = new CustomerPasswords(encoder);

    @ParameterizedTest
    @ValueSource(strings = {"\uD800", "\uDC00", "\uD800A", "A\uDC00"})
    void malformedUnicodeIsRejectedBeforeLengthChecksOrHashing(String malformed) {
        String password = "a".repeat(65) + malformed;
        assertThatThrownBy(() -> passwords.encodeForRegistration(password))
                .isInstanceOfSatisfying(
                        ApiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        assertThatThrownBy(() -> passwords.validateForLogin(password))
                .isInstanceOfSatisfying(
                        ApiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verifyNoInteractions(encoder);
    }

    @ParameterizedTest
    @ValueSource(strings = {"  pass\0word  ", "🙂🙂🙂🙂🙂🙂🙂🙂"})
    void validUnicodeAndNullCharactersReachEncoderUnchanged(String password) {
        when(encoder.encode(password)).thenReturn("hash");
        assertThat(passwords.encodeForRegistration(password)).isEqualTo("hash");
        assertThatCode(() -> passwords.validateForLogin(password)).doesNotThrowAnyException();
        verify(encoder).encode(password);
    }

    @Test
    void registrationAndLoginKeepDifferentLengthErrors() {
        assertThatThrownBy(() -> passwords.encodeForRegistration("🙂".repeat(7)))
                .isInstanceOfSatisfying(
                        ApiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        assertThatThrownBy(() -> passwords.encodeForRegistration("🙂".repeat(65)))
                .isInstanceOfSatisfying(
                        ApiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        assertThatThrownBy(() -> passwords.validateForLogin("🙂".repeat(65)))
                .isInstanceOf(BadCredentialsException.class);
        assertThatCode(() -> passwords.validateForLogin("🙂".repeat(7))).doesNotThrowAnyException();
        assertThatCode(() -> passwords.validateForLogin("🙂".repeat(64))).doesNotThrowAnyException();
        verifyNoInteractions(encoder);
    }
}
