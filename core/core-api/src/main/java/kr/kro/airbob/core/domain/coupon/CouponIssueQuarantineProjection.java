package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;

import com.querydsl.core.annotations.QueryProjection;

public record CouponIssueQuarantineProjection(
	Long id,
	Long couponId,
	Long memberId,
	Integer issueNumber,
	CouponIssueQuarantineCause cause,
	CouponIssueQuarantineStatus status,
	String cancelReason,
	Instant quarantinedAt) {
	@QueryProjection
	public CouponIssueQuarantineProjection {
	}
}
