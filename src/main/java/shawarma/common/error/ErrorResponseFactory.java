package shawarma.common.error;

import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ErrorResponseFactory {

    private final Clock clock;

    public ErrorResponse create(ApiException exception, String path) {
        HttpStatus status = switch (exception.getCode()) {
            case VALIDATION_ERROR, CART_EMPTY -> HttpStatus.BAD_REQUEST;
            case AUTHENTICATION_FAILED -> HttpStatus.UNAUTHORIZED;
            case ACCESS_DENIED -> HttpStatus.FORBIDDEN;
            case RESOURCE_NOT_FOUND, EXTERNAL_IDENTITY_NOT_LINKED -> HttpStatus.NOT_FOUND;
            case PHONE_ALREADY_REGISTERED,
                    EXTERNAL_IDENTITY_CONFLICT,
                    ORDER_IDEMPOTENCY_CONFLICT,
                    ORDER_EVENT_CURSOR_AHEAD,
                    ORDER_EVENT_CURSOR_STALE,
                    EMPLOYEE_USERNAME_ALREADY_REGISTERED,
                    EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED,
                    CART_PLACE_CONFLICT,
                    ITEM_UNAVAILABLE,
                    CART_QUANTITY_LIMIT_EXCEEDED,
                    PLACE_NOT_ACCEPTING_ORDERS,
                    ORDER_AMOUNT_LIMIT_EXCEEDED,
                    ORDER_TEMPORARILY_RESTRICTED,
                    ACTIVE_ORDER_LIMIT_EXCEEDED,
                    ORDER_COOLDOWN_ACTIVE,
                    ORDER_QUANTITY_LIMIT_EXCEEDED,
                    ORDER_VALUE_LIMIT_EXCEEDED,
                    ORDER_STATUS_TRANSITION_NOT_ALLOWED,
                    ORDER_NOT_REVIEWABLE,
                    ORDER_ALREADY_REVIEWED,
                    PROMO_CODE_ALREADY_EXISTS,
                    PROMO_CODE_NOT_APPLICABLE,
                    CANCELLATION_NOT_ALLOWED,
                    PLACE_PAUSE_NOT_ALLOWED,
                    PLACE_COORDINATES_CONFLICT,
                    PHOTO_UPLOAD_EXPIRED -> HttpStatus.CONFLICT;
            case INTERNAL_ERROR -> HttpStatus.INTERNAL_SERVER_ERROR;
            case PHOTO_TOO_LARGE -> HttpStatus.CONTENT_TOO_LARGE;
            case PHOTO_UNSUPPORTED_FORMAT -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            case PHOTO_STORAGE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case REQUEST_ERROR -> throw new IllegalArgumentException("Нужен HTTP-статус ошибки запроса");
        };
        String message = status.is5xxServerError() ? messageFor(status) : exception.getMessage();
        return build(status, exception.getCode(), message, path);
    }

    /** Для ошибок Spring и сервлет-контейнера, у которых нет бизнес-кода. */
    public ErrorResponse create(HttpStatusCode status, String path) {
        if (!status.isError()) {
            throw new IllegalArgumentException("Ожидается HTTP-статус 4xx или 5xx");
        }
        ErrorCode code = switch (status.value()) {
            case 400 -> ErrorCode.VALIDATION_ERROR;
            case 401 -> ErrorCode.AUTHENTICATION_FAILED;
            case 403 -> ErrorCode.ACCESS_DENIED;
            case 404 -> ErrorCode.RESOURCE_NOT_FOUND;
            case 413 -> ErrorCode.PHOTO_TOO_LARGE;
            default -> status.is5xxServerError() ? ErrorCode.INTERNAL_ERROR : ErrorCode.REQUEST_ERROR;
        };
        return build(status, code, messageFor(status), path);
    }

    private ErrorResponse build(HttpStatusCode status, ErrorCode code, String message, String path) {
        HttpStatus knownStatus = HttpStatus.resolve(status.value());
        String error = knownStatus == null ? "HTTP Error" : knownStatus.getReasonPhrase();
        return new ErrorResponse(clock.instant(), status.value(), error, code, message, path);
    }

    private String messageFor(HttpStatusCode status) {
        if (status.is5xxServerError()) {
            return "Внутренняя ошибка сервера";
        }
        return switch (status.value()) {
            case 400 -> "Некорректные данные запроса";
            case 401 -> "Необходима аутентификация";
            case 403 -> "Доступ запрещён";
            case 404 -> "Ресурс не найден";
            case 405 -> "HTTP-метод не поддерживается";
            case 406 -> "Запрошенный формат ответа не поддерживается";
            case 413 -> "Размер загружаемого файла превышает допустимый";
            case 415 -> "Формат тела запроса не поддерживается";
            default -> "Не удалось обработать запрос";
        };
    }
}
