package kr.kro.airbob.core.api.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingRequestCookieException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import kr.kro.airbob.core.domain.accommodation.PublishingFieldRequiredException;
import kr.kro.airbob.core.domain.payment.PaymentOperationInvariantViolationException;
import kr.kro.airbob.core.domain.payment.TossErrorCode;
import kr.kro.airbob.core.domain.payment.TossPaymentException;
import kr.kro.airbob.core.domain.reservation.ReservationInventoryBusyException;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;
import kr.kro.airbob.core.support.response.ErrorResponse;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestControllerAdvice
public class ApiControllerAdvice {

	@ExceptionHandler(BindException.class)
	protected ResponseEntity<ApiResponse<?>> handleBindException(BindException e) {
		BindingResult bindingResult = e.getBindingResult();
		log.info("handleBindException (Validation Failed): fields={}, constraints={}",
			validationFields(bindingResult), validationConstraints(bindingResult));
		final ErrorResponse response = ErrorResponse.of(
			ErrorType.INVALID_INPUT_VALUE, bindingResult);
		return new ResponseEntity<>(ApiResponse.error(response), ErrorType.INVALID_INPUT_VALUE.getStatus());
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	protected ResponseEntity<ApiResponse<?>> handleHttpMessageNotReadableException() {
		log.info("handleHttpMessageNotReadableException: malformed request body");
		final ErrorResponse response = ErrorResponse.of(ErrorType.INVALID_INPUT_VALUE);
		return new ResponseEntity<>(ApiResponse.error(response), ErrorType.INVALID_INPUT_VALUE.getStatus());
	}

	@ExceptionHandler(MissingServletRequestPartException.class)
	protected ResponseEntity<ApiResponse<?>> handleMissingRequestPart(MissingServletRequestPartException exception) {
		log.info("Missing multipart request part: {}", exception.getRequestPartName());
		return ResponseEntity.badRequest().body(ApiResponse.error(ErrorResponse.of(ErrorType.INVALID_INPUT_VALUE)));
	}

	@ExceptionHandler(MissingServletRequestParameterException.class)
	protected ResponseEntity<ApiResponse<?>> handleMissingRequestParameter(
		MissingServletRequestParameterException exception) {
		log.info("Missing required request parameter: {}", exception.getParameterName());
		return ResponseEntity.badRequest().body(ApiResponse.error(ErrorResponse.of(ErrorType.INVALID_INPUT_VALUE)));
	}

	@ExceptionHandler(MaxUploadSizeExceededException.class)
	protected ResponseEntity<ApiResponse<?>> handleUploadSizeExceeded() {
		ErrorType error = ErrorType.UPLOAD_SIZE_EXCEEDED;
		return ResponseEntity.status(error.getStatus()).body(ApiResponse.error(ErrorResponse.of(error)));
	}

	@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
	protected ResponseEntity<ApiResponse<?>> handleUnsupportedMediaType() {
		ErrorType error = ErrorType.UNSUPPORTED_MEDIA_TYPE;
		return ResponseEntity.status(error.getStatus()).body(ApiResponse.error(ErrorResponse.of(error)));
	}

	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	protected ResponseEntity<ApiResponse<?>> handleUnsupportedMethod(HttpRequestMethodNotSupportedException exception) {
		ErrorType error = ErrorType.METHOD_NOT_ALLOWED;
		return ResponseEntity.status(error.getStatus()).headers(exception.getHeaders())
			.body(ApiResponse.error(ErrorResponse.of(error)));
	}

	@ExceptionHandler(TossPaymentException.class)
	protected ResponseEntity<ApiResponse<?>> handleTossPaymentException(TossPaymentException e) {
		TossErrorCode tossErrorCode = e.getErrorCode();
		log.error("Toss Payment Error: type={}, code={}, message={}",
			tossErrorCode.getClass().getSimpleName(), tossErrorCode.name(), tossErrorCode.getErrorCode());

		final ErrorResponse response = ErrorResponse.of(ErrorType.TOSS_PAYMENT_ERROR);
		return new ResponseEntity<>(ApiResponse.error(response), tossErrorCode.getStatusCode());
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	protected ResponseEntity<ApiResponse<?>> handleMethodArgumentTypeMismatchException(
		MethodArgumentTypeMismatchException e) {
		log.info("handleMethodArgumentTypeMismatchException: Parameter '{}' requires type '{}' but value was '{}'",
			e.getName(), e.getRequiredType() != null ? e.getRequiredType().getSimpleName() : "N/A", e.getValue());

		final ErrorResponse response = ErrorResponse.of(ErrorType.INVALID_TYPE_VALUE);
		return new ResponseEntity<>(ApiResponse.error(response), ErrorType.INVALID_TYPE_VALUE.getStatus());
	}

	@ExceptionHandler(NoResourceFoundException.class)
	public ResponseEntity<ApiResponse<?>> handleNoResourceFoundException(NoResourceFoundException e) {
		log.info("No Resource Found: {}", e.getResourcePath());
		final ErrorResponse response = ErrorResponse.of(ErrorType.RESOURCE_NOT_FOUND);
		return new ResponseEntity<>(ApiResponse.error(response), ErrorType.RESOURCE_NOT_FOUND.getStatus());
	}

	@ExceptionHandler(NoHandlerFoundException.class)
	public ResponseEntity<ApiResponse<?>> handleNoHandlerFoundException(NoHandlerFoundException e) {
		log.info("No Handler Found: method={}, path={}", e.getHttpMethod(), e.getRequestURL());
		final ErrorResponse response = ErrorResponse.of(ErrorType.RESOURCE_NOT_FOUND);
		return new ResponseEntity<>(ApiResponse.error(response), ErrorType.RESOURCE_NOT_FOUND.getStatus());
	}

	@ExceptionHandler(MissingRequestCookieException.class)
	protected ResponseEntity<ApiResponse<?>> handleMissingRequestCookieException(
		MissingRequestCookieException e) {
		log.info("handleMissingRequestCookieException: {} - Required cookie '{}' is missing.",
			e.getMessage(), e.getCookieName());
		final ErrorResponse response = ErrorResponse.of(ErrorType.INVALID_INPUT_VALUE);
		return new ResponseEntity<>(ApiResponse.error(response), ErrorType.INVALID_INPUT_VALUE.getStatus());
	}

	@ExceptionHandler(MissingRequestHeaderException.class)
	protected ResponseEntity<ApiResponse<?>> handleMissingRequestHeaderException(
		MissingRequestHeaderException exception) {
		log.info("handleMissingRequestHeaderException: required header '{}' is missing",
			exception.getHeaderName());
		final ErrorResponse response = ErrorResponse.of(ErrorType.INVALID_INPUT_VALUE);
		return new ResponseEntity<>(ApiResponse.error(response), ErrorType.INVALID_INPUT_VALUE.getStatus());
	}

	@ExceptionHandler(PublishingFieldRequiredException.class)
	protected ResponseEntity<ApiResponse<?>> handlePublishingFieldRequiredException(
		PublishingFieldRequiredException e) {
		log.warn("handlePublishingFieldRequiredException: field={}, reason={}", e.getFieldName(), e.getReason());
		final ErrorResponse response = ErrorResponse.of(e.getErrorType(), e.getFieldName(), e.getReason());
		return new ResponseEntity<>(ApiResponse.error(response), e.getErrorType().getStatus());
	}

	@ExceptionHandler(ReservationInventoryBusyException.class)
	protected ResponseEntity<ApiResponse<?>> handleReservationInventoryBusy(
		ReservationInventoryBusyException exception) {
		ErrorType errorType = exception.getErrorType();
		return ResponseEntity.status(errorType.getStatus())
			.header("Retry-After", "1")
			.body(ApiResponse.error(ErrorResponse.of(errorType)));
	}

	@ExceptionHandler(CoreException.class)
	protected ResponseEntity<ApiResponse<?>> handleCoreException(final CoreException e) {
		final ErrorType errorType = e.getErrorType();
		switch (errorType.getLogLevel()) {
			case ERROR -> log.error("CoreException : {} {}", errorType.getCode(), e.getMessage(), e);
			// 원인 없는 일시적 거절(경합·준비 중)은 던진 위치만 보여 주므로 원인이 있을 때만 스택 트레이스(템플릿과 다른 부분)
			case WARN -> {
				if (e.getCause() != null) {
					log.warn("CoreException : {} {}", errorType.getCode(), e.getMessage(), e);
				} else {
					log.warn("CoreException : {} {}", errorType.getCode(), e.getMessage());
				}
			}
			// 클라이언트 오류는 정상 흐름이라 스택 트레이스 없이 한 줄(템플릿과 다른 부분)
			default -> log.info("CoreException : {} {}", errorType.getCode(), e.getMessage());
		}
		final ErrorResponse response = ErrorResponse.of(errorType);
		return new ResponseEntity<>(ApiResponse.error(response), errorType.getStatus());
	}

	@ExceptionHandler(PaymentOperationInvariantViolationException.class)
	protected ResponseEntity<ApiResponse<?>> handlePaymentOperationInvariantViolation(
		PaymentOperationInvariantViolationException e) {
		log.error("Payment operation invariant violation: type={}", e.getClass().getName());
		return internalServerError();
	}

	@ExceptionHandler(Exception.class)
	public ResponseEntity<ApiResponse<?>> handleException(Exception e) {
		log.error("Unhandled exception occurred", e);
		return internalServerError();
	}

	private ResponseEntity<ApiResponse<?>> internalServerError() {
		final ErrorResponse response = ErrorResponse.of(ErrorType.INTERNAL_SERVER_ERROR);
		return new ResponseEntity<>(ApiResponse.error(response), ErrorType.INTERNAL_SERVER_ERROR.getStatus());
	}

	private static List<String> validationFields(BindingResult bindingResult) {
		return bindingResult.getFieldErrors().stream()
			.map(org.springframework.validation.FieldError::getField)
			.distinct()
			.sorted()
			.toList();
	}

	private static List<String> validationConstraints(BindingResult bindingResult) {
		return bindingResult.getAllErrors().stream()
			.map(error -> error.getCode())
			.filter(code -> code != null)
			.distinct()
			.sorted()
			.toList();
	}
}
