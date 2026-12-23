package kr.kro.airbob.core.domain.coupon.messaging.kafka;

import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;
import lombok.Getter;

/**
 * 다시 해도 저장할 수 없어 그 레코드만 DLT로 보낼 실패
 * 오류 처리기가 가장 안쪽 원인으로 재시도 여부를 정하므로 다른 예외를 원인으로 달지 않음
 */
@Getter
public class UnsavableCouponIssueException extends RuntimeException {

	private final CouponIssueQuarantineCause quarantineCause;

	public UnsavableCouponIssueException(CouponIssueQuarantineCause quarantineCause) {
		super("Coupon issue cannot be saved: " + quarantineCause);
		this.quarantineCause = quarantineCause;
	}
}
