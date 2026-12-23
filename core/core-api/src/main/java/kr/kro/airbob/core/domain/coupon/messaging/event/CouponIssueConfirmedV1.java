package kr.kro.airbob.core.domain.coupon.messaging.event;

import java.time.Instant;
import java.util.Objects;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.support.messaging.event.EventDescriptor;
import kr.kro.airbob.core.support.messaging.event.IntegrationEvent;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventDestination;

/**
 * Redis에서 확정됐고 아직 MySQL에 저장되지 않은 쿠폰 발급
 * 다른 이벤트와 달리 outbox를 거치지 않으며, 깨우는 신호가 아니라 저장할 내용 자체
 */
public record CouponIssueConfirmedV1(
	Long couponId,
	Long memberId,
	Integer issueNumber,
	Instant issuedAt) implements IntegrationEvent {

	public static final String TOPIC = IntegrationEventDestination.Topic.COUPON_ISSUANCE;
	public static final EventDescriptor DESCRIPTOR = new EventDescriptor(
		IntegrationEventDestination.COUPON_ISSUANCE,
		"COUPON",
		"COUPON_ISSUE_CONFIRMED",
		"1");
	/** 본문을 해석하지 못해도 어느 발급인지 알 수 있게 함께 싣는 발급 식별자 헤더 */
	public static final String ISSUE_ID_HEADER = "couponIssueId";

	public CouponIssueConfirmedV1 {
		requirePositive(couponId, "couponId");
		requirePositive(memberId, "memberId");
		requirePositive(issueNumber, "issueNumber");
		Objects.requireNonNull(issuedAt, "issuedAt must not be null");
	}

	public static CouponIssueConfirmedV1 from(CouponIssueId issueId) {
		return new CouponIssueConfirmedV1(
			issueId.couponId(), issueId.memberId(), issueId.issueNumber(), issueId.issuedAt());
	}

	public CouponIssueId toIssueId() {
		return new CouponIssueId(couponId, memberId, issueNumber, issuedAt);
	}

	@Override
	public EventDescriptor descriptor() {
		return DESCRIPTOR;
	}

	@Override
	public String aggregateId() {
		return couponId.toString();
	}

	/** 같은 회원의 발급은 같은 파티션, 확정한 순서대로 저장 */
	@Override
	public String partitionKey() {
		return memberId.toString();
	}

	private static void requirePositive(Number value, String fieldName) {
		if (value == null || value.longValue() <= 0) {
			throw new IllegalArgumentException(fieldName + " must be positive");
		}
	}
}
