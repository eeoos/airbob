package kr.kro.airbob.core.domain.coupon.repository.querydsl;

import static kr.kro.airbob.core.domain.coupon.QCouponIssueQuarantine.couponIssueQuarantine;

import java.time.Instant;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;

import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.impl.JPAQueryFactory;

import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineProjection;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineStatus;
import kr.kro.airbob.core.domain.coupon.QCouponIssueQuarantineProjection;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class CouponIssueQuarantineRepositoryImpl implements CouponIssueQuarantineRepositoryCustom {

	private final JPAQueryFactory queryFactory;

	@Override
	public Slice<CouponIssueQuarantineProjection> findAllWithCursor(
		CouponIssueQuarantineStatus status,
		Long lastId,
		Instant lastQuarantinedAt,
		Pageable pageable) {
		List<CouponIssueQuarantineProjection> content = queryFactory
			.select(new QCouponIssueQuarantineProjection(
				couponIssueQuarantine.id, couponIssueQuarantine.couponId, couponIssueQuarantine.memberId,
				couponIssueQuarantine.issueNumber, couponIssueQuarantine.cause, couponIssueQuarantine.status,
				couponIssueQuarantine.cancelReason, couponIssueQuarantine.quarantinedAt))
			.from(couponIssueQuarantine)
			.where(status == null ? null : couponIssueQuarantine.status.eq(status),
				cursorCondition(lastId, lastQuarantinedAt))
			.orderBy(couponIssueQuarantine.quarantinedAt.desc(), couponIssueQuarantine.id.desc())
			.limit((long)pageable.getPageSize() + 1)
			.fetch();

		boolean hasNext = content.size() > pageable.getPageSize();
		if (hasNext) {
			content.remove(pageable.getPageSize());
		}
		return new SliceImpl<>(content, pageable, hasNext);
	}

	private BooleanExpression cursorCondition(Long lastId, Instant lastQuarantinedAt) {
		if (lastId == null || lastQuarantinedAt == null) {
			return null;
		}
		return couponIssueQuarantine.quarantinedAt.lt(lastQuarantinedAt)
			.or(couponIssueQuarantine.quarantinedAt.eq(lastQuarantinedAt).and(couponIssueQuarantine.id.lt(lastId)));
	}
}
