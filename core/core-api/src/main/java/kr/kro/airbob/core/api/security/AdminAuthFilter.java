package kr.kro.airbob.core.api.security;

import java.io.IOException;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

/**
 * 관리자 전용 경로(/api/v1/admin/**) 인가 필터
 * 인증(로그인 여부)은 앞선 SessionAuthFilter 담당, 여기서는 활성 ADMIN 역할만 검사
 * 핸들러 조회 전에 돌아 지원하지 않는 메서드(405)·큰 본문(413) 같은 MVC 오류보다 역할 거절(403/M006)이 먼저
 * 세션에는 회원 ID만 있어 역할은 요청마다 DB에서 조회(관리자 요청은 드물어 비용 무시)
 * 필터 빈은 내장 Tomcat 시작 때 먼저 만들어지므로 회원 서비스는 요청 때 찾음(JPA 빈을 시작 순서에 묶지 않음)
 */
@Component
@RequiredArgsConstructor
public class AdminAuthFilter extends OncePerRequestFilter {

	private final ObjectProvider<MemberService> memberService;
	private final ObjectMapper objectMapper;

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
		throws ServletException, IOException {
		UserInfo userInfo = UserContext.get();
		if (userInfo == null || userInfo.id() == null || !memberService.getObject().isActiveAdmin(userInfo.id())) {
			sendForbiddenError(response);
			return;
		}
		filterChain.doFilter(request, response);
	}

	private void sendForbiddenError(HttpServletResponse response) throws IOException {
		response.setStatus(ErrorType.ADMIN_ACCESS_DENIED.getStatus().value());
		response.setCharacterEncoding("UTF-8");
		response.setContentType("application/json;charset=UTF-8");
		response.getWriter().write(objectMapper.writeValueAsString(ApiResponse.error(ErrorType.ADMIN_ACCESS_DENIED)));
	}
}
