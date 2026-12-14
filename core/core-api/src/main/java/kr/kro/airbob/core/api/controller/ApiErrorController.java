package kr.kro.airbob.core.api.controller;

import java.nio.charset.StandardCharsets;

import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.extern.slf4j.Slf4j;

/**
 * 서블릿 컨테이너가 /error로 보낸 오류(필터에서 새어 나온 예외, 컨테이너의 sendError)의 공통 봉투 응답
 * 상태는 그대로 두고 코드만 상태별로 정함
 * 예외 문구·경로·스택 트레이스는 응답에 담지 않음
 */
@Slf4j
@RestController
public class ApiErrorController implements ErrorController {

	/**
	 * 컨테이너 단계 상태의 공통 코드
	 * 400 C001, 404 R000, 405 C002, 413 I009, 415 C011, 5xx C003, 그 밖의 4xx C001
	 * 앱의 413은 예외 처리기가 직접 답해 여기를 거치지 않음(JSON 본문 1MiB 초과 C012, multipart 한도 초과 I009)
	 * 여기로 오는 413은 컨테이너가 스스로 정한 본문 한도뿐이고 그 한도는 업로드(multipart) 쪽이라 I009 유지
	 */
	public static ErrorType resolveErrorType(int status) {
		return switch (status) {
			case 404 -> ErrorType.RESOURCE_NOT_FOUND;
			case 405 -> ErrorType.METHOD_NOT_ALLOWED;
			case 413 -> ErrorType.UPLOAD_SIZE_EXCEEDED;
			case 415 -> ErrorType.UNSUPPORTED_MEDIA_TYPE;
			default -> status >= 500 ? ErrorType.INTERNAL_SERVER_ERROR : ErrorType.INVALID_INPUT_VALUE;
		};
	}

	// 경로 설정은 Boot의 BasicErrorController·오류 페이지 등록과 같은 spring.web.error.path
	// 오류 전달 없이 /error를 직접 부르면 없는 자원과 같은 404
	// 경로와 예외 문구는 결제 키 같은 값을 담을 수 있어 로그에서 제외
	// 요청 인코딩을 응답 쓰기 전에 UTF-8로 고정, Boot 문자 인코딩 필터(spring.servlet.encoding.force-request)는 ERROR 디스패치를 건너뜀
	// Tomcat이 필터 전에 거절한 요청(TRACE 405, /WEB-INF 404)의 값 없는·잘못된 charset이 응답 쓰기의 경로 해석에서 500을 내던 경로 차단
	@RequestMapping("${spring.web.error.path:${error.path:/error}}")
	public ResponseEntity<ApiResponse<?>> handleError(HttpServletRequest request) {
		request.setCharacterEncoding(StandardCharsets.UTF_8);
		Object statusAttribute = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
		int status = statusAttribute instanceof Integer code ? code : 404;
		ErrorType errorType = resolveErrorType(status);
		if (status >= 500) {
			Object exception = request.getAttribute(RequestDispatcher.ERROR_EXCEPTION);
			log.error("Error dispatch: status={}, code={}, exception={}", status, errorType.getCode(),
				exception == null ? "none" : exception.getClass().getName());
		} else {
			log.info("Error dispatch: status={}, code={}", status, errorType.getCode());
		}
		return ResponseEntity.status(status).body(ApiResponse.error(errorType));
	}
}
