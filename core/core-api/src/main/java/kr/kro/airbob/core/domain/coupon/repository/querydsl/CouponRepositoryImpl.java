package kr.kro.airbob.core.domain.coupon.repository.querydsl;

import static kr.kro.airbob.core.domain.coupon.QCoupon.coupon;
import static kr.kro.airbob.core.domain.coupon.QCouponSavedCount.couponSavedCount;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;

import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.impl.JPAQueryFactory;

import kr.kro.airbob.core.domain.coupon.CouponCampaignProjection;
import kr.kro.airbob.core.domain.coupon.QCouponCampaignProjection;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class CouponRepositoryImpl implements CouponRepositoryCustom {

	private final JPAQueryFactory queryFactory;

	@Override
	public Slice<CouponCampaignProjection> findCampaignsWithCursor(
		LocalDateTime now,
		Long lastId,
		LocalDateTime lastIssueStartAt,
		Pageable pageable) {
		List<CouponCampaignProjection> content = queryFactory
			.select(new QCouponCampaignProjection(
				coupon.id, coupon.name, coupon.description, coupon.discountType, coupon.discountValue,
				coupon.minPaymentPrice, coupon.maxDiscountAmount, coupon.issueStartAt, coupon.issueEndAt,
				coupon.usableFrom, coupon.usableUntil, coupon.totalQuantity,
				couponSavedCount.savedCount.coalesce(0), coupon.eventDate))
			.from(coupon)
			.leftJoin(couponSavedCount).on(couponSavedCount.couponId.eq(coupon.id))
			.where(
				coupon.isActive.isTrue(),
				coupon.stockPreparedAt.isNotNull(),
				coupon.issueEndAt.gt(now),
				cursorCondition(lastId, lastIssueStartAt))
			.orderBy(coupon.issueStartAt.desc(), coupon.id.desc())
			.limit((long)pageable.getPageSize() + 1)
			.fetch();

		boolean hasNext = content.size() > pageable.getPageSize();
		if (hasNext) {
			content.remove(pageable.getPageSize());
		}
		return new SliceImpl<>(content, pageable, hasNext);
	}

	private BooleanExpression cursorCondition(Long lastId, LocalDateTime lastIssueStartAt) {
		if (lastId == null || lastIssueStartAt == null) {
			return null;
		}
		return coupon.issueStartAt.lt(lastIssueStartAt)
			.or(coupon.issueStartAt.eq(lastIssueStartAt).and(coupon.id.lt(lastId)));
	}
}
