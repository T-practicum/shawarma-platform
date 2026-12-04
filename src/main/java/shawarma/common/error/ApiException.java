package shawarma.common.error;

import java.io.Serial;
import java.util.Objects;
import lombok.Getter;

/** Ожидаемая ошибка сценария с сообщением для пользователя. */
public final class ApiException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    @Getter
    private final ErrorCode code;

    public ApiException(ErrorCode code, String message) {
        this(code, message, null);
    }

    public ApiException(ErrorCode code, String message, Throwable cause) {
        super(Objects.requireNonNull(message), cause);
        this.code = Objects.requireNonNull(code);
        if (code == ErrorCode.REQUEST_ERROR) {
            throw new IllegalArgumentException("REQUEST_ERROR задаётся обработчиком HTTP-ошибок");
        }
    }
}
