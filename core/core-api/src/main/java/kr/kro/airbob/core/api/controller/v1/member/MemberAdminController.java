package kr.kro.airbob.core.api.controller.v1.member;

import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.member.request.MemberAdminRequestDto;
import kr.kro.airbob.core.api.controller.v1.member.response.MemberAdminResponseDto;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.member.MemberAdminService;
import kr.kro.airbob.core.domain.member.MemberRole;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class MemberAdminController {

	private final MemberAdminService memberAdminService;

	@PatchMapping("/v1/admin/members/{memberId}/role")
	public ApiResponse<MemberAdminResponseDto.RoleChanged> changeRole(
		@CurrentMemberId
		Long actorId,
		@PathVariable
		Long memberId,
		@RequestBody
		@Valid
		MemberAdminRequestDto.ChangeRole request) {
		MemberRole role = memberAdminService.changeRole(actorId, memberId, request.role(), request.reason());
		return ApiResponse.success(new MemberAdminResponseDto.RoleChanged(memberId, role));
	}
}
