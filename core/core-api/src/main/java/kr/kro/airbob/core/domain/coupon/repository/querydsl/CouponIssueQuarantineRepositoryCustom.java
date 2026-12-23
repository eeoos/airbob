package kr.kro.airbob.core.domain.coupon.repository.querydsl;

import java.time.Instant;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;

import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineProjection;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineStatus;

public interface CouponIssueQuarantineRepositoryCustom {

	/** 최근에 격리된 순서, status가 null이면 모든 처리 상태 */
	Slice<CouponIssueQuarantineProjection> findAllWithCursor(
		CouponIssueQuarantineStatus status,
		Long lastId,
		Instant lastQuarantinedAt,
		Pageable pageable);
}
