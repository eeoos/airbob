package kr.kro.airbob.core.api.security;

import static kr.kro.airbob.core.api.security.PaymentKeyLogMasking.maskRequestPath;

import java.io.IOException;
import java.net.InetAddress;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.kro.airbob.core.api.input.ApiRouteCatalog;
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
	private final ApiRouteCatalog routeCatalog;
	private final ObjectMapper objectMapper;

	// 인증이 필요 없는 경로 목록(메서드 무관)
	// MVC 매핑과 같은 PathPattern으로 디코딩하고 ; 매개변수를 뗀 경로에 맞춰 봄(표기를 바꿔도 MVC와 같은 판정)
	private static final List<PathPattern> PUBLIC_PATHS = parsePatterns(
		"/api/v1/auth/login", // 로그인
		"/api/v1/members" // 회원가입
	);

	// GET 메서드(같은 핸들러가 처리하는 HEAD 포함)일 때만 인증이 필요 없는 경로 목록
	private static final List<PathPattern> PUBLIC_GET_PATHS = parsePatterns(
		"/api/v1/accommodations/{accommodationId}", // 숙소 상세
		"/api/v1/accommodations/{accommodationId}/availability", // 숙소 예약 가능 정보
		"/api/v1/accommodations/{accommodationId}/reviews", // 리뷰 목록
		"/api/v1/search/accommodations", // 검색
		// "/api/v1/search/recommendations",     // 인기 여행지 추천
		"/api/v1/common-codes/{group}" // 공통 코드 조회(공개 상세·검색의 라벨·셀렉트박스), 관리 API(/admin/**)는 별도 보호
	);

	// 이력 기록용 요청 출처
	// X-Source-System 헤더는 시스템 출처(BATCH·PAYMENT_OPERATION) 위조와 열 길이(30자) 초과 위험이 있어 미사용
	// 출처를 보내는 클라이언트가 없어 허용 목록은 API 하나
	private static final String SOURCE_SYSTEM = "API";
	// 이력 client_ip 열 길이(VARCHAR(45))
	private static final int MAX_CLIENT_IP_LENGTH = 45;

	public SessionAuthFilter(SessionAuthenticationService sessionAuthenticationService, ApiRouteCatalog routeCatalog,
		ObjectMapper objectMapper) {
		this.sessionAuthenticationService = sessionAuthenticationService;
		this.routeCatalog = routeCatalog;
		this.objectMapper = objectMapper;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
		throws ServletException, IOException {

		String method = request.getMethod();
		// 해석하지 못하는 경로는 공개 경로로 보지 않음
		Optional<PathContainer> path = ApiRouteCatalog.parsePath(request);

		// HTTP 메서드와 무관하게 항상 공개되는 경로
		boolean isPublicPath = path.filter(value -> matchesAny(PUBLIC_PATHS, value)).isPresent();

		// GET 메서드일 때만 공개되는 경로
		// Spring MVC가 HEAD를 GET 핸들러로 처리하므로 HEAD도 같게 공개
		boolean isPublicGetPath = path.filter(value -> matchesAny(PUBLIC_GET_PATHS, value)).isPresent();
		boolean isPublicGet = ("GET".equals(method) || "HEAD".equals(method)) && isPublicGetPath;
		// 공개 GET 경로에 지원하지 않는 메서드(CORS 사전 요청이 아닌 OPTIONS 포함)는 드러난 경로라 숨길 것이 없어
		// 세션 없이 MVC의 405(C002)로 넘김(결정 J19)
		// 같은 경로의 로그인 필수 메서드(숙소 수정·삭제, 리뷰 작성)는 지원하는 메서드라 그대로 401
		boolean isUnsupportedOnPublicPath = isPublicGetPath && !isPublicGet
			&& routeCatalog.isUnsupportedMethod(request);

		String sessionId = SessionCookie.read(request);
		Long memberId = sessionId == null ? null
			: sessionAuthenticationService.authenticate(sessionId).orElse(null);

		// 인증 검사 로직
		// 공개 경로·공개 GET·공개 경로의 지원하지 않는 메서드가 아닌데 memberId(인증)가 없으면 401
		if (!isPublicPath && !isPublicGet && !isUnsupportedOnPublicPath && memberId == null) {
			log.warn("[SessionAuthFilter] Authentication required (401): {} {}", method, maskRequestPath(request));
			sendUnauthorizedError(response);
			return;
		}

		try {
			if (memberId != null) {
				UserContext.set(new UserInfo(memberId, resolveClientIp(request), SOURCE_SYSTEM));
				log.info("[SessionAuthFilter] Authenticated request (member {}): {} {}", memberId, method,
					maskRequestPath(request));
			} else {
				log.info("[SessionAuthFilter] Public request: {} {}", method, maskRequestPath(request));
			}
			filterChain.doFilter(request, response);
		} finally {
			UserContext.clear();
		}
	}

	private static List<PathPattern> parsePatterns(String... patterns) {
		return Stream.of(patterns).map(PathPatternParser.defaultInstance::parse).toList();
	}

	private static boolean matchesAny(List<PathPattern> patterns, PathContainer path) {
		return patterns.stream().anyMatch(pattern -> pattern.matches(path));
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
	// IP 하나가 아니거나 이력 열 길이(45자)를 넘으면 접속 주소
	private static String resolveClientIp(HttpServletRequest request) {
		String realIp = request.getHeader("X-Real-IP");
		if (realIp != null && realIp.length() <= MAX_CLIENT_IP_LENGTH && isIpLiteral(realIp)) {
			return realIp;
		}
		return request.getRemoteAddr();
	}

	// 이름 조회 없이 IPv4·IPv6 표기만 판정
	private static boolean isIpLiteral(String value) {
		try {
			InetAddress.ofLiteral(value);
			return true;
		} catch (IllegalArgumentException e) {
			return false;
		}
	}
}
