package kr.kro.airbob.core.support.cursor.dto;

import java.time.LocalDateTime;

public record CouponCampaignCursorData(
	Long id,
	LocalDateTime lastIssueStartAt) implements CursorPayload {

	@Override
	public void validate() {
		CursorPayload.super.validate();
		CursorPayload.validateBoundaryTime(lastIssueStartAt);
	}
}
