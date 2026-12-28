package kr.kro.airbob.client.s3;

/**
 * 객체의 앞부분과 그때의 정보
 * size는 읽은 만큼이 아니라 객체 전체의 크기
 */
public record ObjectHead(
	byte[] firstBytes,
	long size,
	String contentType,
	String eTag) {
}
