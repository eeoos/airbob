package kr.kro.airbob.core.api.controller.v1.auth;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.auth.request.AuthRequest.Login;
import kr.kro.airbob.core.api.controller.v1.member.response.MemberResponse;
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

	@PostMapping("/v1/auth/login")
	public ResponseEntity<ApiResponse<Void>> login(
		@Valid
		@RequestBody
		Login request, HttpServletResponse response) {
		String sessionId = authService.login(request.getEmail(), request.getPassword());

		response.addCookie(SessionCookie.create(sessionId));

		return ResponseEntity.ok(ApiResponse.success());
	}

	@PostMapping("/v1/auth/logout")
	public ResponseEntity<ApiResponse<Void>> logout(
		@CookieValue(SessionCookie.NAME)
		String sessionId) {
		authService.logout(sessionId);
		return ResponseEntity.ok(ApiResponse.success());
	}

	@GetMapping("/v1/auth/me")
	public ResponseEntity<ApiResponse<MemberResponse.MeInfo>> getMyInfo(
		@CurrentMemberId
		Long memberId) {
		MemberResponse.MeInfo response = MemberResponse.MeInfo.from(memberService.getMemberInfo(memberId));
		return ResponseEntity.ok(ApiResponse.success(response));
	}
}
