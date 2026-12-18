package kr.kro.airbob.core.api.controller.v1.auth;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.auth.request.AuthRequestDto.Login;
import kr.kro.airbob.core.api.controller.v1.member.response.MemberResponseDto;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.api.security.SessionCookie;
import kr.kro.airbob.core.domain.auth.AuthService;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class AuthController {

	private final AuthService authService;
	private final MemberService memberService;

	// 요청에 실려 온 세션 쿠키는 로그인에 성공할 때 무효화할 이전 세션
	@PostMapping("/v1/auth/login")
	public ApiResponse<Void> login(
		@Valid
		@RequestBody
		Login request,
		@CookieValue(name = SessionCookie.NAME, required = false)
		String presentedSessionId,
		HttpServletResponse response) {
		String sessionId = authService.login(request.getEmail(), request.getPassword(), presentedSessionId);

		response.addHeader(HttpHeaders.SET_COOKIE, SessionCookie.create(sessionId).toString());

		return ApiResponse.success();
	}

	@PostMapping("/v1/auth/logout")
	public ApiResponse<Void> logout(
		@CookieValue(SessionCookie.NAME)
		String sessionId,
		HttpServletResponse response) {
		authService.logout(sessionId);
		response.addHeader(HttpHeaders.SET_COOKIE, SessionCookie.createExpired().toString());
		return ApiResponse.success();
	}

	@GetMapping("/v1/auth/me")
	public ApiResponse<MemberResponseDto.MeInfo> getMyInfo(
		@CurrentMemberId
		Long memberId) {
		MemberResponseDto.MeInfo response = MemberResponseDto.MeInfo.from(memberService.getMemberInfo(memberId));
		return ApiResponse.success(response);
	}
}
