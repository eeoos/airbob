package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;

/** 회원과 비회원에게 보이는 이벤트의 화면 정보, 시작일과 종료일은 한국 날짜 */
public record PublicPromotion(
	Long id,
	String name,
	String description,
	String imageUrl,
	LocalDate startDate,
	LocalDate endDate) {
	public static PublicPromotion from(Promotion promotion) {
		return new PublicPromotion(
			promotion.getId(),
			promotion.getName(),
			promotion.getDescription(),
			promotion.getImageUrl(),
			promotion.getStartDate(),
			promotion.getEndDate());
	}
}
