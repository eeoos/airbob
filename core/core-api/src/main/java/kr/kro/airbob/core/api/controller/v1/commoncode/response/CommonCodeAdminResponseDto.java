package kr.kro.airbob.core.api.controller.v1.commoncode.response;

import kr.kro.airbob.core.domain.commoncode.CommonCodeDetail;
import lombok.Builder;

/**
 * 관리자 화면용 공통 코드 응답
 */
@Builder
public record CommonCodeAdminResponseDto(
	String code,
	String name,
	String description,
	int sortOrder,
	boolean active) {
	public static CommonCodeAdminResponseDto from(CommonCodeDetail commonCode) {
		return CommonCodeAdminResponseDto.builder()
			.code(commonCode.code())
			.name(commonCode.name())
			.description(commonCode.description())
			.sortOrder(commonCode.sortOrder())
			.active(commonCode.active())
			.build();
	}
}
