package kr.kro.airbob.core.domain.coupon.daily;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.repository.DailyCouponPolicyRepository;
import lombok.RequiredArgsConstructor;

/** 이벤트 기본값의 조회 구현 컴포넌트, 행은 마이그레이션이 넣으므로 없으면 잘못된 DB */
@Component
@RequiredArgsConstructor
public class DailyCouponPolicyReader {

	private final DailyCouponPolicyRepository policyRepository;

	public DailyCouponPolicy read() {
		return policyRepository.findById(DailyCouponPolicy.ID).orElseThrow(this::createMissingRowException);
	}

	/** 수정용으로 기본값 행을 FOR UPDATE로 잠금 */
	public DailyCouponPolicy readForUpdate() {
		return policyRepository.findByIdForUpdate(DailyCouponPolicy.ID).orElseThrow(this::createMissingRowException);
	}

	private IllegalStateException createMissingRowException() {
		return new IllegalStateException("The daily coupon policy row is missing");
	}
}
