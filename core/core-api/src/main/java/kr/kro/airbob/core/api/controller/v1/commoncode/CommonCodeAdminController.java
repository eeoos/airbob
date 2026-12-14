package kr.kro.airbob.core.api.controller.v1.commoncode;

import java.util.List;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.commoncode.request.CommonCodeGroupRequestDto;
import kr.kro.airbob.core.api.controller.v1.commoncode.request.CommonCodeRequestDto;
import kr.kro.airbob.core.api.controller.v1.commoncode.response.CommonCodeAdminResponseDto;
import kr.kro.airbob.core.api.controller.v1.commoncode.response.CommonCodeGroupResponseDto;
import kr.kro.airbob.core.api.input.PathFormat;
import kr.kro.airbob.core.domain.commoncode.CommonCodeAdminService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

/**
 * 공통 코드 관리 API
 * ADMIN 전용, AdminAuthFilter가 /api/v1/admin/** 보호
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class CommonCodeAdminController {

	private final CommonCodeAdminService commonCodeAdminService;

	@GetMapping("/v1/admin/common-code-groups")
	public ApiResponse<List<CommonCodeGroupResponseDto>> getGroups() {
		List<CommonCodeGroupResponseDto> groups = commonCodeAdminService.getGroups().stream()
			.map(CommonCodeGroupResponseDto::from)
			.toList();
		return ApiResponse.success(groups);
	}

	@PostMapping("/v1/admin/common-code-groups")
	@ResponseStatus(HttpStatus.CREATED)
	public ApiResponse<CommonCodeGroupResponseDto> createGroup(
		@RequestBody
		@Valid
		CommonCodeGroupRequestDto.Create request) {

		CommonCodeGroupResponseDto created = CommonCodeGroupResponseDto.from(
			commonCodeAdminService.createGroup(request.toNewCommonCodeGroup()));
		return ApiResponse.success(created);
	}

	@PatchMapping("/v1/admin/common-code-groups/{groupCode}")
	public ApiResponse<CommonCodeGroupResponseDto> updateGroup(
		@PathVariable
		@PathFormat(PathFormat.Kind.COMMON_CODE_IDENTIFIER)
		String groupCode,
		@RequestBody
		@Valid
		CommonCodeGroupRequestDto.Update request) {

		CommonCodeGroupResponseDto updated = CommonCodeGroupResponseDto.from(commonCodeAdminService.updateGroup(
			groupCode.toUpperCase(Locale.ROOT), request.toPatch()));
		return ApiResponse.success(updated);
	}

	// 비활성 포함 전체 조회(관리 화면용)
	@GetMapping("/v1/admin/common-codes/{group}")
	public ApiResponse<List<CommonCodeAdminResponseDto>> getAll(
		@PathVariable
		@PathFormat(PathFormat.Kind.COMMON_CODE_IDENTIFIER)
		String group) {
		List<CommonCodeAdminResponseDto> codes = commonCodeAdminService.getAll(group.toUpperCase(Locale.ROOT)).stream()
			.map(CommonCodeAdminResponseDto::from)
			.toList();
		return ApiResponse.success(codes);
	}

	@PostMapping("/v1/admin/common-codes/{group}")
	@ResponseStatus(HttpStatus.CREATED)
	public ApiResponse<CommonCodeAdminResponseDto> create(
		@PathVariable
		@PathFormat(PathFormat.Kind.COMMON_CODE_IDENTIFIER)
		String group,
		@RequestBody
		@Valid
		CommonCodeRequestDto.Create request) {

		CommonCodeAdminResponseDto created = CommonCodeAdminResponseDto.from(
			commonCodeAdminService.create(group.toUpperCase(Locale.ROOT), request.toNewCommonCode()));
		return ApiResponse.success(created);
	}

	@PatchMapping("/v1/admin/common-codes/{group}/{code}")
	public ApiResponse<CommonCodeAdminResponseDto> update(
		@PathVariable
		@PathFormat(PathFormat.Kind.COMMON_CODE_IDENTIFIER)
		String group,
		@PathVariable
		@PathFormat(PathFormat.Kind.COMMON_CODE_IDENTIFIER)
		String code,
		@RequestBody
		@Valid
		CommonCodeRequestDto.Update request) {

		CommonCodeAdminResponseDto updated = CommonCodeAdminResponseDto.from(
			commonCodeAdminService.update(group.toUpperCase(Locale.ROOT), code, request.toPatch()));
		return ApiResponse.success(updated);
	}
}
