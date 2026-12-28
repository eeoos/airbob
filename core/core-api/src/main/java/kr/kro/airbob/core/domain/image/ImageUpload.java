package kr.kro.airbob.core.domain.image;

import java.util.UUID;

/** 파일 하나를 올릴 주소와, 올린 뒤 확정할 때 쓰는 ID */
public record ImageUpload(
	UUID uploadId,
	String uploadUrl) {
}
