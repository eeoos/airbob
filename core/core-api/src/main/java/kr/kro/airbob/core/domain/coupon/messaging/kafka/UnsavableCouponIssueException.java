package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;
import lombok.Getter;

/**
 * 다시 해도 저장할 수 없어 그 레코드만 격리할 실패
 */
@Getter
public class UnsavableCouponIssueException extends RuntimeException {

	private final CouponIssueQuarantineCause quarantineCause;

	public UnsavableCouponIssueException(CouponIssueQuarantineCause quarantineCause) {
		super("Coupon issue cannot be saved: " + quarantineCause);
		this.quarantineCause = quarantineCause;
	}

	/** 컨테이너가 감싼 실패에서 찾은 격리 원인 */
	static CouponIssueQuarantineCause findQuarantineCause(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof UnsavableCouponIssueException unsavable) {
				return unsavable.getQuarantineCause();
			}
		}
		throw new IllegalArgumentException("Failure has no coupon issue quarantine cause", failure);
	}
}
