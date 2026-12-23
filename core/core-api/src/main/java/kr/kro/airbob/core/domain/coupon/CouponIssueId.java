package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * 확정된 발급 하나를 가리키는 식별자
 * 이 값만으로 저장할 메시지를 다시 만들 수 있고, 같은 회원이 취소 뒤 다시 받은 발급과도 구별됨
 */
public record CouponIssueId(long couponId, long memberId, int issueNumber, Instant issuedAt) {

	/**
	 * 캠페인:회원:번호:확정 시각(마이크로초)
	 */
	public String toValue() {
		return couponId + ":" + memberId + ":" + issueNumber + ":"
			+ ChronoUnit.MICROS.between(Instant.EPOCH, issuedAt);
	}
}
