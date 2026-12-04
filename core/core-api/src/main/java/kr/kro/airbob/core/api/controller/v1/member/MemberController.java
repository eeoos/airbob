package kr.kro.airbob.core.api.controller.v1.member;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.member.request.MemberRequest;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class MemberController {

	private final MemberService memberService;

	@PostMapping("/v1/members")
	public ResponseEntity<ApiResponse<Void>> signup(
		@RequestBody
		@Valid
		MemberRequest.Signup request) {
		memberService.createMember(request.toNewMember());
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success());
	}
}
