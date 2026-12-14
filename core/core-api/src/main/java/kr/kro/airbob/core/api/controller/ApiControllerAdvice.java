package kr.kro.airbob.core.api.controller;

import java.util.List;
import java.util.Set;

import org.apache.tomcat.util.http.InvalidParameterException;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestCookieException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import jakarta.servlet.http.HttpServletRequest;
import kr.kro.airbob.core.api.input.ApiRouteCatalog;
import kr.kro.airbob.core.domain.payment.PaymentOperationInvariantViolationException;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorField;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.core.exc.InputCoercionException;
import tools.jackson.core.exc.StreamConstraintsException;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class ApiControllerAdvice {

	private final ApiRouteCatalog routeCatalog;

	// 쿼리 바인딩(검색 조건)에 형 오류가 있으면 가장 앞 단계인 형 오류만 C004로
	// 형 오류가 없으면 검증 위반 전체를 C001로, 본문 필드는 JSON 이름·쿼리 필드는 쿼리 이름
	@ExceptionHandler(BindException.class)
	protected ResponseEntity<ApiResponse<?>> handleBindException(BindException e) {
		BindingResult bindingResult = e.getBindingResult();
		List<FieldError> bindingFailures = bindingResult.getFieldErrors().stream()
			.filter(FieldError::isBindingFailure)
			.toList();
		if (!bindingFailures.isEmpty()) {
			List<ErrorField> errors = ErrorField.fromParameters(bindingFailures);
			log.info("handleBindException (Binding Failed): fields={}", collectFieldNames(errors));
			return respondWithError(ErrorType.INVALID_TYPE_VALUE, errors);
		}
		List<ErrorField> errors = isRequestBody(e)
			? ErrorField.fromJsonBody(bindingResult.getFieldErrors())
			: ErrorField.fromParameters(bindingResult.getFieldErrors());
		log.info("handleBindException (Validation Failed): fields={}, constraints={}",
			collectFieldNames(errors), validationConstraints(bindingResult));
		return respondWithError(ErrorType.INVALID_INPUT_VALUE, errors);
	}

	// JSON 본문을 읽지 못함, 실패가 여럿이어도 Jackson이 던진 하나만 답함(어느 것인지는 정하지 않음)
	// 등록되지 않은 필드는 C001과 등록된 부모의 JSON 이름 뒤에 보낸 키 그대로 이은 field
	// 값을 그 필드의 형으로 읽지 못함(형 불일치, 자료형 범위를 넘는 정수, 표기가 다른 시각·날짜·시간·UUID·enum,
	// 문자열이 아닌 자리의 빈 문자열)은 C004와 그 필드의 JSON 경로
	// 문법·구조 오류(깨진 JSON, 빈 본문, 최상위가 객체가 아님, 뒤에 붙은 내용, 같은 키, 깊이·숫자 길이 한도)는
	// C001과 null인 error.data
	// UTF-8이 아닌 본문은 변환기가 해석 전에 Jackson 원인 없이 거절, 같은 C001과 null
	// 보낸 키와 거절 값은 사용자 입력이라 로그에서 제외, 로그는 등록된 이름의 경로와 예외 종류만
	@ExceptionHandler(HttpMessageNotReadableException.class)
	protected ResponseEntity<ApiResponse<?>> handleHttpMessageNotReadableException(HttpMessageNotReadableException e) {
		UnrecognizedPropertyException unknown = findCause(e, UnrecognizedPropertyException.class);
		if (unknown != null) {
			List<JacksonException.Reference> path = unknown.getPath();
			String parent = toJsonPath(path.subList(0, Math.max(path.size() - 1, 0)));
			log.info("Unknown JSON body property under '{}'", parent);
			String field = parent.isEmpty() ? unknown.getPropertyName() : parent + "." + unknown.getPropertyName();
			return respondWithError(ErrorType.INVALID_INPUT_VALUE, List.of(ErrorField.ofUnknownField(field)));
		}
		JacksonException jackson = findCause(e, JacksonException.class);
		Class<?> requiredType = jackson == null || isSyntaxError(e) ? null : findRequiredType(e);
		if (requiredType != null && !jackson.getPath().isEmpty()) {
			String field = toJsonPath(jackson.getPath());
			log.info("Unreadable JSON body value: field={}, type={}", field, requiredType.getSimpleName());
			return respondWithError(ErrorType.INVALID_TYPE_VALUE,
				List.of(ErrorField.ofUnreadableBodyValue(field, requiredType)));
		}
		log.info("Malformed JSON request body: {}",
			jackson == null ? "no JSON cause" : jackson.getClass().getSimpleName());
		return new ResponseEntity<>(ApiResponse.error(ErrorType.INVALID_INPUT_VALUE),
			ErrorType.INVALID_INPUT_VALUE.getStatus());
	}

	@ExceptionHandler(MissingServletRequestPartException.class)
	protected ResponseEntity<ApiResponse<?>> handleMissingRequestPart(MissingServletRequestPartException exception) {
		log.info("Missing multipart request part: {}", exception.getRequestPartName());
		return respondMissingInput(exception.getRequestPartName());
	}

	@ExceptionHandler(MissingServletRequestParameterException.class)
	protected ResponseEntity<ApiResponse<?>> handleMissingRequestParameter(
		MissingServletRequestParameterException exception) {
		log.info("Missing required request parameter: {}", exception.getParameterName());
		return respondMissingInput(exception.getParameterName());
	}

	@ExceptionHandler(MaxUploadSizeExceededException.class)
	protected ResponseEntity<ApiResponse<?>> handleUploadSizeExceeded() {
		ErrorType error = ErrorType.UPLOAD_SIZE_EXCEEDED;
		return ResponseEntity.status(error.getStatus()).body(ApiResponse.error(error));
	}

	// 크기 한도 초과(위 처리기)가 아닌 multipart 해석 실패(boundary 없음, 깨진 본문)
	// 핸들러를 찾기 전 DispatcherServlet이 해석해 로그인 없이 어느 경로로도 올 수 있는 입력 오류
	@ExceptionHandler(MultipartException.class)
	protected ResponseEntity<ApiResponse<?>> handleMalformedMultipart() {
		log.info("Malformed multipart request");
		return ResponseEntity.badRequest().body(ApiResponse.error(ErrorType.INVALID_INPUT_VALUE));
	}

	@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
	protected ResponseEntity<ApiResponse<?>> handleUnsupportedMediaType() {
		ErrorType error = ErrorType.UNSUPPORTED_MEDIA_TYPE;
		return ResponseEntity.status(error.getStatus()).body(ApiResponse.error(error));
	}

	// Allow는 요청 경로의 가장 구체적인 매핑 패턴의 메서드(GET이 있으면 HEAD, OPTIONS 제외)
	// Spring이 핸들러 조회에서 던진 405는 변수 경로의 메서드까지 담으므로 다시 계산
	// /api/v1 밖이라 경로 목록에 없으면 예외가 담은 메서드 그대로
	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	protected ResponseEntity<ApiResponse<?>> handleUnsupportedMethod(HttpRequestMethodNotSupportedException exception,
		HttpServletRequest request) {
		ErrorType error = ErrorType.METHOD_NOT_ALLOWED;
		Set<HttpMethod> allow = routeCatalog.findAllowHeaderMethods(request);
		ResponseEntity.BodyBuilder response = ResponseEntity.status(error.getStatus());
		if (allow.isEmpty()) {
			response.headers(exception.getHeaders());
		} else {
			response.allow(allow.toArray(HttpMethod[]::new));
		}
		return response.body(ApiResponse.error(error));
	}

	// 경로·쿼리 값을 그 형으로 읽지 못함, 응답에 매개변수 이름과 기대한 형
	// 거절 값은 응답과 로그에서 제외
	// 디코딩한 값의 줄바꿈이 가짜 로그 줄을 만들 수 있음
	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	protected ResponseEntity<ApiResponse<?>> handleMethodArgumentTypeMismatchException(
		MethodArgumentTypeMismatchException e) {
		Class<?> requiredType = e.getRequiredType() != null
			? e.getRequiredType() : e.getParameter().getNestedParameterType();
		log.info("handleMethodArgumentTypeMismatchException: Parameter '{}' requires type '{}'",
			e.getName(), requiredType.getSimpleName());
		return respondWithError(ErrorType.INVALID_TYPE_VALUE,
			List.of(ErrorField.ofTypeMismatch(e.getName(), requiredType)));
	}

	// Tomcat의 요청 매개변수(쿼리·폼 본문) 해석 실패(잘못된 퍼센트 인코딩·UTF-8 등)
	// 형 오류와 같은 400(C004), 어느 매개변수인지 알 수 없어 error.data는 null
	// 예외 문구에 매개변수 값(비밀번호 등)이 들어 있어 문구는 로그에서 제외
	@ExceptionHandler(InvalidParameterException.class)
	protected ResponseEntity<ApiResponse<?>> handleInvalidParameter(InvalidParameterException e) {
		log.info("Request parameters could not be parsed: errorCode={}", e.getErrorCode());
		return new ResponseEntity<>(ApiResponse.error(ErrorType.INVALID_TYPE_VALUE),
			ErrorType.INVALID_TYPE_VALUE.getStatus());
	}

	@ExceptionHandler(NoResourceFoundException.class)
	public ResponseEntity<ApiResponse<?>> handleNoResourceFoundException(NoResourceFoundException e) {
		// 경로에 결제 키 같은 값이 섞일 수 있어 경로는 남기지 않음, 같은 요청은 nginx 접근 로그에 가린 경로로 남음
		log.info("No Resource Found");
		return new ResponseEntity<>(ApiResponse.error(ErrorType.RESOURCE_NOT_FOUND),
			ErrorType.RESOURCE_NOT_FOUND.getStatus());
	}

	@ExceptionHandler(NoHandlerFoundException.class)
	public ResponseEntity<ApiResponse<?>> handleNoHandlerFoundException(NoHandlerFoundException e) {
		log.info("No Handler Found: method={}", e.getHttpMethod());
		return new ResponseEntity<>(ApiResponse.error(ErrorType.RESOURCE_NOT_FOUND),
			ErrorType.RESOURCE_NOT_FOUND.getStatus());
	}

	@ExceptionHandler(MissingRequestCookieException.class)
	protected ResponseEntity<ApiResponse<?>> handleMissingRequestCookieException(
		MissingRequestCookieException e) {
		log.info("handleMissingRequestCookieException: {} - Required cookie '{}' is missing.",
			e.getMessage(), e.getCookieName());
		return respondMissingInput(e.getCookieName());
	}

	@ExceptionHandler(MissingRequestHeaderException.class)
	protected ResponseEntity<ApiResponse<?>> handleMissingRequestHeaderException(
		MissingRequestHeaderException exception) {
		log.info("handleMissingRequestHeaderException: required header '{}' is missing",
			exception.getHeaderName());
		return respondMissingInput(exception.getHeaderName());
	}

	@ExceptionHandler(CoreException.class)
	protected ResponseEntity<ApiResponse<?>> handleCoreException(final CoreException e) {
		final ErrorType errorType = e.getErrorType();
		final String summary = summarize(e);
		switch (errorType.getLogLevel()) {
			case ERROR -> log.error("CoreException : {}", summary, e);
			// 원인 없는 일시적 거절(경합·준비 중)은 던진 위치만 보여 주므로 원인이 있을 때만 스택 트레이스(템플릿과 다른 부분)
			case WARN -> {
				if (e.getCause() != null) {
					log.warn("CoreException : {}", summary, e);
				} else {
					log.warn("CoreException : {}", summary);
				}
			}
			// 클라이언트 오류는 정상 흐름이라 스택 트레이스 없이 한 줄(템플릿과 다른 부분)
			default -> log.info("CoreException : {}", summary);
		}
		final ResponseEntity.BodyBuilder response = ResponseEntity.status(errorType.getStatus());
		if (errorType == ErrorType.RESERVATION_INVENTORY_BUSY) {
			// 짧은 재고 잠금 경합이라 1초 뒤 같은 요청으로 재시도하도록 안내
			response.header("Retry-After", "1");
		}
		return response.body(ApiResponse.error(errorType, e.getData()));
	}

	// 코드와 메시지, data가 있으면 data까지(data는 응답에도 실리는 값)
	// 등록되지 않은 쿼리 이름처럼 사용자가 보낸 이름은 표식으로 바꿔 남김
	private static String summarize(CoreException e) {
		final String summary = e.getErrorType().getCode() + " " + e.getMessage();
		return e.getData() == null ? summary : summary + " " + ErrorField.toLogText(e.getData());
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
		return new ResponseEntity<>(ApiResponse.error(ErrorType.INTERNAL_SERVER_ERROR),
			ErrorType.INTERNAL_SERVER_ERROR.getStatus());
	}

	// 빠진 필수 쿼리·헤더·파트·쿠키는 400(C001)과 그 이름 한 항목
	private static ResponseEntity<ApiResponse<?>> respondMissingInput(String name) {
		return respondWithError(ErrorType.INVALID_INPUT_VALUE, List.of(ErrorField.ofMissing(name)));
	}

	private static ResponseEntity<ApiResponse<?>> respondWithError(ErrorType errorType, Object data) {
		return new ResponseEntity<>(ApiResponse.error(errorType, data), errorType.getStatus());
	}

	// 토큰을 읽는 단계의 실패(문법, 같은 키, 깊이·숫자 길이 한도)
	// 자료형 범위를 넘는 정수(InputCoercionException)는 토큰은 읽었으므로 제외
	private static boolean isSyntaxError(Throwable e) {
		return findCause(e, StreamConstraintsException.class) != null
			|| (findCause(e, StreamReadException.class) != null && findCause(e, InputCoercionException.class) == null);
	}

	// 값을 읽으려던 필드의 형, 형 불일치나 자료형 범위 초과가 아니면 null
	private static Class<?> findRequiredType(Throwable e) {
		MismatchedInputException mismatch = findCause(e, MismatchedInputException.class);
		if (mismatch != null) {
			return mismatch.getTargetType();
		}
		InputCoercionException coercion = findCause(e, InputCoercionException.class);
		return coercion == null ? null : coercion.getTargetType();
	}

	// Jackson 경로의 JSON 경로 표기(address_info.postal_code, amenity_infos[0].count)
	private static String toJsonPath(List<JacksonException.Reference> path) {
		StringBuilder jsonPath = new StringBuilder();
		for (JacksonException.Reference reference : path) {
			if (reference.getPropertyName() != null) {
				if (!jsonPath.isEmpty()) {
					jsonPath.append('.');
				}
				jsonPath.append(reference.getPropertyName());
			} else if (reference.getIndex() >= 0) {
				jsonPath.append('[').append(reference.getIndex()).append(']');
			}
		}
		return jsonPath.toString();
	}

	private static <T extends Throwable> T findCause(Throwable throwable, Class<T> type) {
		for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
			if (type.isInstance(cause)) {
				return type.cast(cause);
			}
		}
		return null;
	}

	private static boolean isRequestBody(BindException e) {
		return e instanceof MethodArgumentNotValidException exception
			&& exception.getParameter().hasParameterAnnotation(RequestBody.class);
	}

	private static List<String> collectFieldNames(List<ErrorField> errors) {
		return errors.stream().map(ErrorField::field).toList();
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
