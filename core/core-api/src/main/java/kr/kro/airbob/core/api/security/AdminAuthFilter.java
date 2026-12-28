package kr.kro.airbob.core.api.security;

import java.io.IOException;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.kro.airbob.core.domain.member.MemberRole;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

/**
 * 관리자 전용 경로(/api/v1/admin/**) 인가 필터
 * 인증(로그인 여부)은 앞선 SessionAuthFilter 담당, 여기서는 세션 회원의 상태와 역할 검사
 * 세션은 남았는데 회원이 활성이 아니면 인증이 끝난 것으로 보아 401/M004, 활성 회원이지만 ADMIN이 아니면 403/M006
 * 핸들러 조회 전에 돌아 지원하지 않는 메서드(405)·본문 형식(415) 같은 MVC 오류보다 이 거절이 먼저
 * 세션에는 회원 ID만 있어 상태와 역할은 요청마다 DB에서 조회(관리자 요청은 드물어 비용 무시)
 * 필터 빈은 내장 Tomcat 시작 때 먼저 만들어지므로 회원 서비스는 요청 때 찾음(JPA 빈을 시작 순서에 묶지 않음)
 * 역할 조회 장애는 MVC 공통 예외 처리로 넘겨 다른 API와 같은 500(C003) 응답·오류 로그
 */
@Slf4j
@Component
public class AdminAuthFilter extends OncePerRequestFilter {

	private final ObjectProvider<MemberService> memberService;
	private final ObjectProvider<HandlerExceptionResolver> exceptionResolver;
	private final ObjectMapper objectMapper;

	public AdminAuthFilter(ObjectProvider<MemberService> memberService,
		@Qualifier("handlerExceptionResolver")
		ObjectProvider<HandlerExceptionResolver> exceptionResolver,
		ObjectMapper objectMapper) {
		this.memberService = memberService;
		this.exceptionResolver = exceptionResolver;
		this.objectMapper = objectMapper;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
		throws ServletException, IOException {
		UserInfo userInfo = UserContext.get();
		if (userInfo == null || userInfo.id() == null) {
			log.info("[AdminAuthFilter] admin access denied (403), no authenticated member: {} {}",
				request.getMethod(), request.getRequestURI());
			sendError(response, ErrorType.ADMIN_ACCESS_DENIED);
			return;
		}
		Optional<MemberRole> role;
		try {
			role = memberService.getObject().getActiveRole(userInfo.id());
		} catch (RuntimeException exception) {
			// 역할 조회에서 난 예외만 넘기고, 뒤 필터 체인의 예외는 원래 경로 그대로
			if (exceptionResolver.getObject().resolveException(request, response, null, exception) == null) {
				throw exception;
			}
			return;
		}
		if (role.isEmpty()) {
			log.info("[AdminAuthFilter] admin access denied (401), member not active: member={} {} {}",
				userInfo.id(), request.getMethod(), request.getRequestURI());
			sendError(response, ErrorType.UNAUTHORIZED_ACCESS);
			return;
		}
		if (role.get() != MemberRole.ADMIN) {
			log.info("[AdminAuthFilter] admin access denied (403): member={} {} {}",
				userInfo.id(), request.getMethod(), request.getRequestURI());
			sendError(response, ErrorType.ADMIN_ACCESS_DENIED);
			return;
		}
		filterChain.doFilter(request, response);
	}

	private void sendError(HttpServletResponse response, ErrorType errorType) throws IOException {
		response.setStatus(errorType.getStatus().value());
		response.setCharacterEncoding("UTF-8");
		response.setContentType("application/json;charset=UTF-8");
		response.getWriter().write(objectMapper.writeValueAsString(ApiResponse.error(errorType)));
	}
}
