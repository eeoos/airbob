package kr.kro.airbob.core.api.controller.v1.commoncode.response;

import kr.kro.airbob.core.domain.commoncode.CommonCodeDetail;
import lombok.Builder;

/**
 * 셀렉트 박스/목록 노출용 공통 코드 응답
 */
@Builder
public record CommonCodeResponseDto(
	String code,
	String name,
	int sortOrder) {
	public static CommonCodeResponseDto from(CommonCodeDetail commonCode) {
		return CommonCodeResponseDto.builder()
			.code(commonCode.code())
			.name(commonCode.name())
			.sortOrder(commonCode.sortOrder())
			.build();
	}
}
