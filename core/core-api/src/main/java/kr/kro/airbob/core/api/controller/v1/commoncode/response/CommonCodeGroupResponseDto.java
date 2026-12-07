package kr.kro.airbob.core.api.controller.v1.commoncode.response;

import kr.kro.airbob.core.domain.commoncode.CommonCodeGroupDetail;
import lombok.Builder;

@Builder
public record CommonCodeGroupResponseDto(
	String groupCode,
	String groupName,
	String description,
	boolean active) {
	public static CommonCodeGroupResponseDto from(CommonCodeGroupDetail group) {
		return CommonCodeGroupResponseDto.builder()
			.groupCode(group.groupCode())
			.groupName(group.groupName())
			.description(group.description())
			.active(group.active())
			.build();
	}
}
