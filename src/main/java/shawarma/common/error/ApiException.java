package shawarma.common.error;

import java.util.Objects;
import lombok.Getter;

/** Ожидаемая ошибка сценария с сообщением для пользователя. */
public class ApiException extends RuntimeException {

    @Getter
    private final ErrorCode code;

    public ApiException(ErrorCode code, String message) {
        super(Objects.requireNonNull(message));
        this.code = Objects.requireNonNull(code);
        if (code == ErrorCode.REQUEST_ERROR) {
            throw new IllegalArgumentException("REQUEST_ERROR задаётся обработчиком HTTP-ошибок");
        }
    }
}
