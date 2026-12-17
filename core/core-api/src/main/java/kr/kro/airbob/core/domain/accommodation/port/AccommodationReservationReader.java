package kr.kro.airbob.core.domain.accommodation.port;

import java.time.Instant;

/**
 * 숙소 수정에 필요한 예약 정보
 * reservation의 ReservationReader가 구현해 accommodation이 reservation에 의존하지 않음
 */
public interface AccommodationReservationReader {

	/**
	 * 숙소에 체크아웃 전이면서 재고를 점유한 예약이 있는지 여부
	 * 숙소 행을 잠근 트랜잭션 안에서 예약 행을 FOR SHARE로 읽어, 결제 진입처럼 커밋 전인 예약 변경을 기다린 뒤 최신 상태로 판단
	 */
	boolean existsFutureInventoryReservationForShare(Long accommodationId, Instant now);
}
