package shawarma.customer.auth.application;

import java.nio.charset.StandardCharsets;

import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

@Component
public class CustomerPasswords {

    private static final int MIN_LENGTH = 8;
    private static final int MAX_LENGTH = 64;
    private static final int MAX_BYTES = 72;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    // Используем для проверки при неизвестном телефоне.
    private final String dummyHash =
            encoder.encode("customer-dummy-password");

    public String encodeForRegistration(String password) {
        validateUnicode(password);

        int length = password.codePointCount(0, password.length());

        if (length < MIN_LENGTH || length > MAX_LENGTH) {
            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "Пароль должен содержать от 8 до 64 символов");
        }

        if (exceedsByteLimit(password)) {
            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "Пароль должен занимать не более 72 байт в UTF-8");
        }

        return encoder.encode(password);
    }

    public void validateForLogin(String password) {
        validateUnicode(password);

        int length = password.codePointCount(0, password.length());

        if (length > MAX_LENGTH || exceedsByteLimit(password)) {
            throw new BadCredentialsException("Неверные учётные данные");
        }
    }

    public boolean matches(String password, String passwordHash) {
        String hash = passwordHash == null ? dummyHash : passwordHash;
        return encoder.matches(password, hash);
    }

    private boolean exceedsByteLimit(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES;
    }

    private void validateUnicode(String password) {
        boolean invalid = password.codePoints().anyMatch(codePoint ->
                codePoint >= Character.MIN_SURROGATE
                        && codePoint <= Character.MAX_SURROGATE);

        if (invalid) {
            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "Пароль содержит некорректную Unicode-последовательность");
        }
    }
}