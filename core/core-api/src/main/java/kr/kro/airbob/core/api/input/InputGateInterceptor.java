package kr.kro.airbob.core.api.input;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

/**
 * 입력 관문: 핸들러를 정한 뒤 인자 해석 전에 한 곳에서 경로·쿼리·헤더 원문과 본문 종류를 검사
 * 인자 선언 순서와 무관하게 405 → 경로 → 쿼리 → 헤더 → Content-Type(415) → 본문 없는 API의 본문 → 파일 파트(413·400) 순서
 * 405는 매핑의 가장 구체적인 패턴 기준이라 고정 경로 이름과 CORS 사전 요청이 아닌 OPTIONS에도 적용
 * 인증(401)·관리자(403)는 앞선 서블릿 필터, JSON 본문의 크기(413)·해석·필드 검증은 뒤의 인자 해석 단계
 * multipart는 지연 해석(spring.servlet.multipart.resolve-lazily)이라 파트 검사에서 처음 읽음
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
		// 고정 경로 이름에 변수 경로의 메서드로 온 요청(GET /payments/confirm 등)도 405
		// CORS 사전 요청이 아닌 OPTIONS는 Spring의 자동 OPTIONS 처리기 대신 405(문서에 없는 메서드)
		Set<String> allowed = routeCatalog.findAllowedMethods(request);
		if (!allowed.isEmpty() && !ApiRouteCatalog.isAllowed(request.getMethod(), allowed)
			&& !CorsUtils.isPreFlightRequest(request)) {
			throw new HttpRequestMethodNotSupportedException(request.getMethod(), allowed);
		}
		Optional<HandlerInputs> inputs = routeCatalog.findInputs(handlerMethod);
		if (inputs.isEmpty()) {
			return true;
		}
		inputs.get().checkPath(request);
		inputs.get().checkQuery(request);
		inputs.get().checkHeaders(request);
		inputs.get().checkContentType(request);
		inputs.get().checkBodyless(request);
		inputs.get().checkParts(request);
		return true;
	}
}
