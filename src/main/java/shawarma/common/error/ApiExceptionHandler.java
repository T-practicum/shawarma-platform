package shawarma.common.error;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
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

	@ExceptionHandler({AuthenticationException.class, AccessDeniedException.class})
	public ResponseEntity<ErrorResponse> handleSecurityException(Exception exception, ServletWebRequest request) {
		var authentication = SecurityContextHolder.getContext().getAuthentication();
		// Отказ @PreAuthorize у анонимного пользователя тоже означает 401.
		HttpStatus status = exception instanceof AuthenticationException || !trustResolver.isAuthenticated(authentication)
				? HttpStatus.UNAUTHORIZED : HttpStatus.FORBIDDEN;
		var response = ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON);
		if (status == HttpStatus.UNAUTHORIZED) {
			response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
		}
		return response.body(errors.create(status, request.getRequest().getRequestURI()));
	}

	@ExceptionHandler(ApiException.class)
	public ResponseEntity<ErrorResponse> handleApiException(ApiException exception, ServletWebRequest request) {
		ErrorResponse body = errors.create(exception, request.getRequest().getRequestURI());
		if (body.status() >= 500) {
			log.error("Ошибка обработки запроса", exception);
		}
		var response = ResponseEntity.status(body.status()).contentType(MediaType.APPLICATION_JSON);
		if (body.status() == HttpStatus.UNAUTHORIZED.value()) {
			response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
		}
		return response.body(body);
	}

	@Override
	protected @Nullable ResponseEntity<Object> handleExceptionInternal(
			Exception exception, @Nullable Object body, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		if (status.is5xxServerError()) {
			log.error("Ошибка обработки запроса", exception);
		}
		ErrorResponse error = errors.create(status, ((ServletWebRequest) request).getRequest().getRequestURI());
		HttpHeaders responseHeaders = new HttpHeaders();
		responseHeaders.putAll(headers);
		// Формат ошибок един для всех запросов, включая неподдерживаемый Accept.
		responseHeaders.setContentType(MediaType.APPLICATION_JSON);
		if (status.value() == HttpStatus.UNAUTHORIZED.value() && responseHeaders.getFirst(HttpHeaders.WWW_AUTHENTICATE) == null) {
			responseHeaders.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
		}
		return super.handleExceptionInternal(exception, error, responseHeaders, status, request);
	}

	@ExceptionHandler(Exception.class)
	public ResponseEntity<ErrorResponse> handleUnexpectedException(Exception exception, ServletWebRequest request) {
		log.error("Ошибка обработки запроса", exception);
		ErrorResponse body = errors.create(HttpStatus.INTERNAL_SERVER_ERROR, request.getRequest().getRequestURI());
		return ResponseEntity.internalServerError().contentType(MediaType.APPLICATION_JSON).body(body);
	}
}
