package kr.kro.airbob.core.api.security;

import java.io.IOException;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.kro.airbob.core.domain.auth.SessionAuthenticationService;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

@Component
@Slf4j
public class SessionAuthFilter extends OncePerRequestFilter {

	private final SessionAuthenticationService sessionAuthenticationService;
	private final ObjectMapper objectMapper;
	private final AntPathMatcher pathMatcher = new AntPathMatcher();

	// 세션을 확인하지 않는 경로 목록(메서드 무관)
	// 로그인한 채 가입해도 감사 기록(생성자·가입 이력 작성자)에 요청자가 남지 않고, 무효 쿠키·세션 저장소 장애와 무관
	// 로그인은 요청의 쿠키를 성공 때 무효화할 이전 세션으로만 씀(AuthController)
	private static final Set<String> SESSION_FREE_PATHS = Set.of(
		"/api/v1/auth/login", // 로그인
		"/api/v1/members" // 회원가입
	);

	// GET 메서드(같은 핸들러가 처리하는 HEAD 포함)일 때만 인증이 필요 없는 경로 목록
	private static final String[] PUBLIC_GET_PATHS = {
		"/api/v1/accommodations/*", // 숙소 상세
		"/api/v1/accommodations/*/availability", // 숙소 예약 가능 정보
		"/api/v1/accommodations/*/reviews", // 리뷰 목록
		"/api/v1/search/accommodations", // 검색
		"/api/v1/common-codes/*", // 공통 코드 조회(공개 상세·검색의 라벨·셀렉트박스), 관리 API(/admin/**)는 별도 보호
		"/api/v1/promotions", // 쿠폰 이벤트 목록
		"/api/v1/promotions/*", // 쿠폰 이벤트 상세, 관리 API(/admin/**)는 별도 보호
		"/api/v1/coupons", // 쿠폰 캠페인 목록(발급·발급 결과 확인은 로그인 필요)
		// "/api/v1/search/recommendations"     // 인기 여행지 추천
	};

	// 이력 기록용 요청 출처
	// X-Source-System 헤더는 시스템 출처(BATCH·PAYMENT_OPERATION) 위조와 열 길이(30자) 초과 위험이 있어 미사용
	// 출처를 보내는 클라이언트가 없어 허용 목록은 API 하나
	private static final String SOURCE_SYSTEM = "API";

	public SessionAuthFilter(SessionAuthenticationService sessionAuthenticationService, ObjectMapper objectMapper) {
		this.sessionAuthenticationService = sessionAuthenticationService;
		this.objectMapper = objectMapper;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
		throws ServletException, IOException {

		String path = request.getRequestURI();
		String method = request.getMethod();
		String sessionId = SessionCookie.read(request);
		Long memberId = null;

		if (isPublicGet(method, path)) {
			memberId = authenticateOrAnonymous(sessionId, method, path);
		} else if (SESSION_FREE_PATHS.stream().noneMatch(p -> pathMatcher.match(p, path))) {
			// 쿠키가 없으면 세션 저장소와 관계없이 401
			// 세션 저장소 오류는 필터 밖으로 던져 /error의 500(C003), 회원의 로그인 상태를 401로 단정하지 않음
			Optional<Long> authenticated = sessionId == null ? Optional.empty()
				: sessionAuthenticationService.authenticate(sessionId);
			if (authenticated.isEmpty()) {
				log.warn("[SessionAuthFilter] Authentication required (401): {} {}", method, path);
				sendUnauthorizedError(response);
				return;
			}
			memberId = authenticated.get();
		}

		try {
			if (memberId != null) {
				UserContext.set(new UserInfo(memberId, resolveClientIp(request), SOURCE_SYSTEM));
				log.info("[SessionAuthFilter] Authenticated request (member {}): {} {}", memberId, method, path);
			} else {
				log.info("[SessionAuthFilter] Public request: {} {}", method, path);
			}
			filterChain.doFilter(request, response);
		} finally {
			UserContext.clear();
		}
	}

	// GET 메서드일 때만 공개되는 경로
	// Spring MVC가 HEAD를 GET 핸들러로 처리하므로 HEAD도 같게 공개
	private boolean isPublicGet(String method, String path) {
		return ("GET".equals(method) || "HEAD".equals(method))
			&& Arrays.stream(PUBLIC_GET_PATHS).anyMatch(p -> pathMatcher.match(p, path));
	}

	// 공개 GET은 쿠키가 유효하면 회원으로, 무효하거나 세션 저장소 장애·시간 초과로 확인하지 못하면 쿠키 없는 요청과 같게 처리
	private Long authenticateOrAnonymous(String sessionId, String method, String path) {
		if (sessionId == null) {
			return null;
		}
		try {
			return sessionAuthenticationService.authenticate(sessionId).orElse(null);
		} catch (RuntimeException exception) {
			log.warn("[SessionAuthFilter] Session check failed on a public path; continuing anonymously: {} {}",
				method, path, exception);
			return null;
		}
	}

	private void sendUnauthorizedError(HttpServletResponse response) throws IOException {
		ApiResponse<?> apiResponse = ApiResponse.error(ErrorType.UNAUTHORIZED_ACCESS);

		response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
		response.setCharacterEncoding("UTF-8");
		response.setContentType("application/json;charset=UTF-8");

		String jsonResponse = objectMapper.writeValueAsString(apiResponse);
		response.getWriter().write(jsonResponse);
	}

	// 이력 기록용 클라이언트 IP
	// nginx가 접속 주소로 덮어쓰는 X-Real-IP만 사용(X-Forwarded-For는 클라이언트가 첫 값을 정할 수 있어 미사용)
	// 헤더가 없으면 접속 주소
	// 운영에서 밖으로 열린 입구는 nginx뿐이라 값은 검사하지 않음, nginx 없이 실행하면 직접 보낸 값도 그대로 기록
	private static String resolveClientIp(HttpServletRequest request) {
		String realIp = request.getHeader("X-Real-IP");
		return realIp != null ? realIp : request.getRemoteAddr();
	}
}
