package kr.kro.airbob.core.api.controller;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ErrorReportValve;
import org.apache.coyote.ActionCode;
import org.apache.coyote.http11.Http11InputBuffer;
import org.apache.tomcat.util.res.StringManager;
import org.springframework.http.MediaType;

import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

/**
 * 앱에 닿기 전 Tomcat이 거절한 요청(경로 인코딩, 요청 줄, 헤더 등)의 공통 봉투 응답
 * 호스트의 HTML 오류 보고 밸브를 대신함
 * 상태는 그대로 두고 코드는 /error와 같은 표, 400만 원인에 따라 C001(헤더 크기 초과)·C004(그 밖)
 * 어느 입력인지 알 수 없어 error.data는 null
 * 예외 문구·경로는 응답과 로그에 담지 않음
 */
@Slf4j
public class ContainerErrorReportValve extends ErrorReportValve {

	private static final String HEADER_TOO_LARGE_MESSAGE = StringManager.getManager(Http11InputBuffer.class)
		.getString("iib.requestheadertoolarge.error");

	private final ObjectMapper objectMapper;

	public ContainerErrorReportValve(ObjectMapper objectMapper) {
		this.objectMapper = objectMapper;
	}

	// 부모 report와 같은 조건(4xx·5xx, 아직 쓴 본문 없음, 처음 보고, 입출력 가능)에서만 씀
	@Override
	protected void report(Request request, Response response, Throwable throwable) {
		int status = response.getStatus();
		if (status < 400 || response.getContentWritten() > 0 || !response.setErrorReported()) {
			return;
		}
		AtomicBoolean ioAllowed = new AtomicBoolean(false);
		response.getCoyoteResponse().action(ActionCode.IS_IO_ALLOWED, ioAllowed);
		if (!ioAllowed.get()) {
			return;
		}
		ErrorType errorType = resolveErrorType(status, throwable);
		log.info("Container error report: status={}, code={}", status, errorType.getCode());
		try {
			response.setContentType(MediaType.APPLICATION_JSON_VALUE);
			response.setCharacterEncoding(StandardCharsets.UTF_8.name());
			Writer writer = response.getReporter();
			if (writer != null) {
				writer.write(objectMapper.writeValueAsString(ApiResponse.error(errorType)));
				response.finishResponse();
			}
		} catch (IOException | IllegalStateException exception) {
			// 연결이 끊겨 쓰지 못한 응답은 연결 종료와 같음
		}
	}

	// 요청 줄과 헤더를 합친 크기가 한도(server.max-http-request-header-size)를 넘은 400은 C001
	// 그 밖의 400(경로 인코딩·정규화, 요청 줄·헤더 이름의 허용 밖 문자, Host 누락·중복, 헤더 수 초과,
	// 잘못된 Content-Length)은 요청을 읽지 못한 C004
	// 헤더 크기 초과는 Tomcat이 같은 JVM 로케일로 만든 예외 문구와 비교해 판별
	private static ErrorType resolveErrorType(int status, Throwable throwable) {
		if (status != 400) {
			return ApiErrorController.resolveErrorType(status);
		}
		return throwable instanceof IllegalArgumentException
			&& HEADER_TOO_LARGE_MESSAGE.equals(throwable.getMessage())
				? ErrorType.INVALID_INPUT_VALUE : ErrorType.INVALID_TYPE_VALUE;
	}
}
