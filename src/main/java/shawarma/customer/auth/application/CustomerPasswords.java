package shawarma.customer.auth.application;

import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;

@Component
@RequiredArgsConstructor
public class CustomerPasswords {

    private static final int MIN_LENGTH = 8;
    private static final int MAX_LENGTH = 64;

    // Используем для проверки при неизвестном телефоне.
    private static final String DUMMY_HASH = "$argon2id$v=19$m=12288,t=3,p=1$EPpf80Zru7NLetfdJRHNxg$ysxl/pXYnsb42ss/r8R5GEaSAOar77a6uikxzAUjv/0";

    private final PasswordEncoder encoder;

    public String encodeForRegistration(String password) {
        validateUnicode(password);

        int length = password.codePointCount(0, password.length());

        if (length < MIN_LENGTH || length > MAX_LENGTH) {
            throw new ApiException(
                    ErrorCode.VALIDATION_ERROR,
                    "Пароль должен содержать от 8 до 64 символов");
        }

        return encoder.encode(password);
    }

    public void validateForLogin(String password) {
        validateUnicode(password);

        int length = password.codePointCount(0, password.length());

        if (length > MAX_LENGTH) {
            throw new BadCredentialsException("Неверные учётные данные");
        }
    }

    public boolean matches(String password, String passwordHash) {
        String hash = passwordHash == null ? DUMMY_HASH : passwordHash;
        return encoder.matches(password, hash);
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
