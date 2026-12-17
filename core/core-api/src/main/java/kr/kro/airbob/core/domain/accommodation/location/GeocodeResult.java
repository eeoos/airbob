package kr.kro.airbob.core.domain.accommodation.location;

/**
 * 주소의 좌표 찾기 결과
 * 찾음, 그 주소의 결과 없음, 주소와 무관하게 서비스를 쓸 수 없음 중 하나
 */
public sealed interface GeocodeResult {

	/** 첫 결과의 좌표 */
	record Found(double latitude, double longitude) implements GeocodeResult {
	}

	/** 외부 서비스가 이 주소의 결과가 없다고 답함 */
	record NotFound() implements GeocodeResult {
	}

	/** 시간 초과, 연결 실패, 5xx, 한도 초과, 인증 거절, 사용 꺼짐처럼 주소와 무관한 실패 */
	record Unavailable() implements GeocodeResult {
	}
}
