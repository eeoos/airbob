package kr.kro.airbob.core.domain.coupon.daily;

import java.time.LocalDate;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import lombok.RequiredArgsConstructor;

/** 매일 여는 이벤트의 켜짐 여부와 기본값 관리 */
@Service
@RequiredArgsConstructor
public class DailyCouponPolicyService {

	private final DailyCouponPolicyReader policyReader;
	private final CouponReader couponReader;

	@Transactional(readOnly = true)
	public DailyCouponPolicyDetail getPolicy() {
		return toDetail(policyReader.read());
	}

	/** 기본값 행을 잠근 뒤 읽은 값에 합쳐, 동시에 온 수정이 서로의 변경을 지우지 않음 */
	@Transactional
	public DailyCouponPolicyDetail updatePolicy(DailyCouponPolicyPatch patch) {
		DailyCouponPolicy policy = policyReader.readForUpdate();
		policy.update(patch);
		policy.validateConfiguration();
		return toDetail(policy);
	}

	private DailyCouponPolicyDetail toDetail(DailyCouponPolicy policy) {
		LocalDate earliest = policy.resolveEarliestEventDate(CouponTime.toKoreanTime(couponReader.readDatabaseNow()));
		return DailyCouponPolicyDetail.of(policy, couponReader.readFirstDateWithoutEvent(earliest));
	}
}
