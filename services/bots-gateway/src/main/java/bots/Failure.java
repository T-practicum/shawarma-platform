package bots;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

class Failure extends RuntimeException {
    final int status;
    final String code;

    Failure(int status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }

    static Failure invalid() {
        return new Failure(400, "VALIDATION_ERROR");
    }

    static Failure unauthorized() {
        return new Failure(401, "AUTHENTICATION_FAILED");
    }

    static Failure missing() {
        return new Failure(404, "RESOURCE_NOT_FOUND");
    }

    static Failure unavailable() {
        return new Failure(503, "INTEGRATION_UNAVAILABLE");
    }
}

@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler({
        Failure.class,
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class,
        RestClientException.class,
        org.springframework.dao.DataAccessException.class
    })
    ResponseEntity<?> handle(Exception exception, HttpServletRequest request) {
        Failure error = switch (exception) {
            case Failure failure -> failure;
            case RestClientException ignored -> Failure.unavailable();
            case org.springframework.dao.DataAccessException ignored -> Failure.unavailable();
            default -> Failure.invalid();
        };
        String title = HttpStatus.valueOf(error.status).getReasonPhrase();
        return ResponseEntity.status(error.status)
                .body(Map.of(
                        "timestamp",
                        Instant.now().toString(),
                        "status",
                        error.status,
                        "error",
                        title,
                        "code",
                        error.code,
                        "message",
                        title,
                        "path",
                        request.getRequestURI()));
    }
}
