package kr.kro.airbob.core.domain.image;

/** 업로드 주소를 받으려고 알린 파일의 형식과 크기(바이트), 아직 올라오지 않은 파일 */
public record NewImageUpload(
	String contentType,
	long size) {
}
