package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 확정된 발급 하나를 가리키는 식별자
 * 이 값만으로 저장할 메시지를 다시 만들 수 있고, 같은 회원이 취소 뒤 다시 받은 발급과도 구별됨
 */
public record CouponIssueId(long couponId, long memberId, int issueNumber, Instant issuedAt) {

	private static final Pattern VALUE = Pattern.compile("(\\d{1,18}):(\\d{1,18}):([1-9]\\d{0,8}):(\\d{1,18})");

	/**
	 * toValue로 만든 글자에서 되돌린 식별자
	 * @throws IllegalArgumentException 발급 식별자가 아닌 글자
	 */
	public static CouponIssueId from(String value) {
		Matcher matcher = VALUE.matcher(value == null ? "" : value);
		if (!matcher.matches()) {
			throw new IllegalArgumentException("not a coupon issue ID");
		}
		return new CouponIssueId(Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2)),
			Integer.parseInt(matcher.group(3)),
			Instant.EPOCH.plus(Long.parseLong(matcher.group(4)), ChronoUnit.MICROS));
	}

	/**
	 * 캠페인:회원:번호:확정 시각(마이크로초)
	 */
	public String toValue() {
		return couponId + ":" + memberId + ":" + issueNumber + ":"
			+ ChronoUnit.MICROS.between(Instant.EPOCH, issuedAt);
	}
}
