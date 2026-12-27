package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;

/**
 * 관리자가 보는 이벤트 하나
 * @param appliesFrom 지금 이벤트 값으로 회차를 만들 수 있는 첫 한국 날짜, 없으면 null
 */
public record PromotionDetail(
	PromotionItem promotion,
	LocalDate appliesFrom) {
}
