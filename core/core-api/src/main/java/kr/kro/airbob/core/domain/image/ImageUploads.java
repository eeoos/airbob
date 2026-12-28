package kr.kro.airbob.core.domain.image;

import java.time.Instant;
import java.util.List;

/** 한 번에 발급한 업로드 주소(요청한 파일 순서)와 함께 만료되는 시각 */
public record ImageUploads(
	List<ImageUpload> uploads,
	Instant expiresAt) {
}
