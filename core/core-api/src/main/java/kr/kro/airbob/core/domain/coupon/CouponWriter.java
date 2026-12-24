package kr.kro.airbob.core.domain.coupon;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import lombok.RequiredArgsConstructor;

/** 쿠폰 정책의 생성과 삭제 구현 컴포넌트, 정책 잠금은 호출하는 쪽이 먼저 잡음 */
@Component
@RequiredArgsConstructor
public class CouponWriter {

	private final CouponRepository couponRepository;

	public Long create(Coupon coupon) {
		return couponRepository.save(coupon).getId();
	}

	public void delete(Coupon coupon) {
		couponRepository.delete(coupon);
	}
}
