package kr.kro.airbob.core.support.cursor.dto;

import java.time.LocalDateTime;

public record CursorData(
	Long id,
	LocalDateTime lastCreatedAt) implements CursorPayload {

	@Override
	public void validate() {
		CursorPayload.super.validate();
		CursorPayload.validateBoundaryTime(lastCreatedAt);
	}
}
