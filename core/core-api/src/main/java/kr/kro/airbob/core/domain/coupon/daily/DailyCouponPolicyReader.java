package kr.kro.airbob.core.domain.coupon.daily;

import java.util.Optional;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.repository.DailyCouponPolicyRepository;
import lombok.RequiredArgsConstructor;

/** 이벤트 기본값의 조회 구현 컴포넌트, 행은 마이그레이션이 넣으므로 없으면 잘못된 DB */
@Component
@RequiredArgsConstructor
public class DailyCouponPolicyReader {

	private final DailyCouponPolicyRepository policyRepository;

	public DailyCouponPolicy read() {
		return requirePresent(policyRepository.findById(DailyCouponPolicy.ID));
	}

	/** 수정용으로 기본값 행을 FOR UPDATE로 잠금 */
	public DailyCouponPolicy readForUpdate() {
		return requirePresent(policyRepository.findByIdForUpdate(DailyCouponPolicy.ID));
	}

	private DailyCouponPolicy requirePresent(Optional<DailyCouponPolicy> policy) {
		return policy.orElseThrow(() -> new IllegalStateException("The daily coupon policy row is missing"));
	}
}
