package kr.kro.airbob.core.api.input;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

/**
 * 입력 관문: 핸들러를 정한 뒤 인자 해석 전에 한 곳에서 경로·쿼리 원문을 검사
 * 인자 선언 순서와 무관하게 405 → 경로 → 쿼리 → (파일 업로드의 Content-Type 415) 순서
 * 인증(401)·관리자(403)는 앞선 서블릿 필터, 헤더·본문 미디어 타입(415)·크기(413)·본문 해석은 뒤의 인자 해석 단계
 * 형식 오류는 서비스 호출 전에 끝나 대상 조회·소유권·업무 조건보다 먼저이고 데이터를 바꾸지 않음
 * 실패는 예외로 던져 공통 예외 처리(ApiControllerAdvice)가 응답
 */
@Component
@RequiredArgsConstructor
public class InputGateInterceptor implements HandlerInterceptor {

	private final ApiRouteCatalog routeCatalog;

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
		throws Exception {
		if (!(handler instanceof HandlerMethod handlerMethod)) {
			return true;
		}
		Optional<HandlerInputs> inputs = routeCatalog.findInputs(handlerMethod);
		if (inputs.isEmpty()) {
			return true;
		}
		// 고정 경로 이름에 변수 경로의 메서드로 온 요청(GET /payments/confirm 등)도 405
		Set<String> allowed = routeCatalog.findAllowedMethods(request);
		if (!allowed.isEmpty() && !ApiRouteCatalog.isAllowed(request.getMethod(), allowed)) {
			throw new HttpRequestMethodNotSupportedException(request.getMethod(), allowed);
		}
		inputs.get().checkPath(request);
		inputs.get().checkQuery(request);
		inputs.get().checkMultipartContentType(request);
		return true;
	}
}
