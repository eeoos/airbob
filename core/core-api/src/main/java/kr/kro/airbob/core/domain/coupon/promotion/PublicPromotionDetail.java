package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDateTime;

/**
 * 회원과 비회원이 보는 이벤트 하나
 * @param coupon 오늘 회차, 활성이고 재고 준비를 마쳤으며 발급 종료 전일 때만 있고 아니면 null
 * @param nextIssueStartAt coupon 다음에(coupon이 null이면 지금부터) 가장 먼저 열릴 회차의 발급 시작(UTC), 없으면 null
 */
public record PublicPromotionDetail(
	PublicPromotion promotion,
	PublicPromotionCoupon coupon,
	LocalDateTime nextIssueStartAt) {
}
