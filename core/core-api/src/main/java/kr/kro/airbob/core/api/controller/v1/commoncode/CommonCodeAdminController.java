package kr.kro.airbob.core.api.controller.v1.commoncode;

import java.util.List;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.commoncode.request.CommonCodeGroupRequest;
import kr.kro.airbob.core.api.controller.v1.commoncode.request.CommonCodeRequest;
import kr.kro.airbob.core.api.controller.v1.commoncode.response.CommonCodeAdminResponse;
import kr.kro.airbob.core.api.controller.v1.commoncode.response.CommonCodeGroupResponse;
import kr.kro.airbob.core.domain.commoncode.CommonCodeAdminService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

/**
 * 공통 코드 관리 API (ADMIN 전용 — AdminAuthInterceptor 가 /api/v1/admin/** 보호).
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class CommonCodeAdminController {

	private final CommonCodeAdminService commonCodeAdminService;

	@GetMapping("/v1/admin/common-code-groups")
	public ResponseEntity<ApiResponse<List<CommonCodeGroupResponse>>> getGroups() {
		List<CommonCodeGroupResponse> groups = commonCodeAdminService.getGroups().stream()
			.map(CommonCodeGroupResponse::from)
			.toList();
		return ResponseEntity.ok(ApiResponse.success(groups));
	}

	@PostMapping("/v1/admin/common-code-groups")
	public ResponseEntity<ApiResponse<CommonCodeGroupResponse>> createGroup(
		@RequestBody
		@Valid
		CommonCodeGroupRequest.Create request) {

		CommonCodeGroupResponse created = CommonCodeGroupResponse.from(
			commonCodeAdminService.createGroup(request.toNewCommonCodeGroup()));
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(created));
	}

	@PatchMapping("/v1/admin/common-code-groups/{groupCode}")
	public ResponseEntity<ApiResponse<CommonCodeGroupResponse>> updateGroup(
		@PathVariable
		String groupCode,
		@RequestBody
		@Valid
		CommonCodeGroupRequest.Update request) {

		CommonCodeGroupResponse updated = CommonCodeGroupResponse.from(commonCodeAdminService.updateGroup(
			groupCode.toUpperCase(Locale.ROOT), request.toPatch()));
		return ResponseEntity.ok(ApiResponse.success(updated));
	}

	// 비활성 포함 전체 조회(관리 화면용)
	@GetMapping("/v1/admin/common-codes/{group}")
	public ResponseEntity<ApiResponse<List<CommonCodeAdminResponse>>> getAll(
		@PathVariable
		String group) {
		List<CommonCodeAdminResponse> codes = commonCodeAdminService.getAll(group.toUpperCase(Locale.ROOT)).stream()
			.map(CommonCodeAdminResponse::from)
			.toList();
		return ResponseEntity.ok(ApiResponse.success(codes));
	}

	@PostMapping("/v1/admin/common-codes/{group}")
	public ResponseEntity<ApiResponse<CommonCodeAdminResponse>> create(
		@PathVariable
		String group,
		@RequestBody
		@Valid
		CommonCodeRequest.Create request) {

		CommonCodeAdminResponse created = CommonCodeAdminResponse.from(
			commonCodeAdminService.create(group.toUpperCase(Locale.ROOT), request.toNewCommonCode()));
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(created));
	}

	@PatchMapping("/v1/admin/common-codes/{group}/{code}")
	public ResponseEntity<ApiResponse<CommonCodeAdminResponse>> update(
		@PathVariable
		String group,
		@PathVariable
		String code,
		@RequestBody
		@Valid
		CommonCodeRequest.Update request) {

		CommonCodeAdminResponse updated = CommonCodeAdminResponse.from(
			commonCodeAdminService.update(group.toUpperCase(Locale.ROOT), code, request.toPatch()));
		return ResponseEntity.ok(ApiResponse.success(updated));
	}
}
