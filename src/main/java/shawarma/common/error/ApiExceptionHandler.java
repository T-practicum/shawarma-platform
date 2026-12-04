package shawarma.common.error;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
@RequiredArgsConstructor
@Slf4j
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private final ErrorResponseFactory errors;
    private final AuthenticationTrustResolver trustResolver = new AuthenticationTrustResolverImpl();

    // ошибки доступа
    @ExceptionHandler({AuthenticationException.class, AccessDeniedException.class})
    public ResponseEntity<ErrorResponse> handleSecurityException(Exception exception, ServletWebRequest request) {
        HttpStatus status = resolveSecurityStatus(exception);
        String path = getRequestUri(request);
        ErrorResponse body = exception instanceof BadCredentialsException
                ? errors.create(new ApiException(ErrorCode.AUTHENTICATION_FAILED, "Неверный логин или пароль"), path)
                : errors.create(status, path);
        return buildJsonResponse(status.value(), body);
    }

    // ошибки бизнес-логики
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ErrorResponse> handleApiException(ApiException exception, ServletWebRequest request) {
        ErrorResponse body = errors.create(exception, getRequestUri(request));
        if (HttpStatusCode.valueOf(body.status()).is5xxServerError()) {
            log.error("Ошибка обработки запроса", exception);
        }
        return buildJsonResponse(body.status(), body);
    }

    // непредвиденные сбои (NPE, падение БД и прочее)
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpectedException(Exception exception, ServletWebRequest request) {
        log.error("Ошибка обработки запроса", exception);
        ErrorResponse body = errors.create(HttpStatus.INTERNAL_SERVER_ERROR, getRequestUri(request));
        return buildJsonResponse(HttpStatus.INTERNAL_SERVER_ERROR.value(), body);
    }

    // некорректный запрос
    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(
            @NonNull Exception exception,
            @Nullable Object body,
            @NonNull HttpHeaders headers,
            @NonNull HttpStatusCode status,
            @NonNull WebRequest request) {
        if (status.is5xxServerError()) {
            log.error("Ошибка обработки запроса", exception);
        }
        ErrorResponse error = errors.create(status, getRequestUri(request));
        HttpHeaders responseHeaders = prepareJsonHeaders(headers, status.value());
        return super.handleExceptionInternal(exception, error, responseHeaders, status, request);
    }

    private HttpStatus resolveSecurityStatus(Exception exception) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        // Отказ @PreAuthorize у анонимного пользователя тоже означает 401.
        if (exception instanceof AuthenticationException || !trustResolver.isAuthenticated(authentication)) {
            return HttpStatus.UNAUTHORIZED;
        }
        return HttpStatus.FORBIDDEN;
    }

    private ResponseEntity<ErrorResponse> buildJsonResponse(int status, ErrorResponse body) {
        var response = ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON);
        if (status == HttpStatus.UNAUTHORIZED.value()) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return response.body(body);
    }

    private HttpHeaders prepareJsonHeaders(HttpHeaders existingHeaders, int status) {
        HttpHeaders headers = new HttpHeaders();
        headers.putAll(existingHeaders);
        // Формат ошибок един для всех запросов, включая неподдерживаемый Accept.
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (status == HttpStatus.UNAUTHORIZED.value() && headers.getFirst(HttpHeaders.WWW_AUTHENTICATE) == null) {
            headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return headers;
    }

    private String getRequestUri(WebRequest request) {
        return ((ServletWebRequest) request).getRequest().getRequestURI();
    }
}
