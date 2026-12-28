package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 회원과 비회원이 보는 이벤트 하나
 * @param coupon 오늘 회차, 활성이고 재고 준비를 마쳤으며 발급 종료 전일 때만 있음
 * @param nextIssueStartAt coupon 다음에(coupon이 없으면 지금부터) 가장 먼저 열릴 회차의 발급 시작(UTC)
 * @param serverTime coupon과 발급 상태, nextIssueStartAt을 정할 때 쓴 시각(UTC), 읽은 DB 시각에 그 뒤 흐른 시간을 더한 값
 */
public record PublicPromotionDetail(
	PublicPromotion promotion,
	Optional<PublicPromotionCoupon> coupon,
	Optional<LocalDateTime> nextIssueStartAt,
	LocalDateTime serverTime) {
}
