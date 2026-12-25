package kr.kro.airbob.core.domain.coupon.repository.querydsl;

import static kr.kro.airbob.core.domain.coupon.QCoupon.coupon;
import static kr.kro.airbob.core.domain.coupon.QMemberCoupon.memberCoupon;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;

import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.CaseBuilder;
import com.querydsl.core.types.dsl.EnumExpression;
import com.querydsl.core.types.dsl.Expressions;
import com.querydsl.jpa.impl.JPAQueryFactory;

import kr.kro.airbob.core.domain.coupon.MemberCouponFilterType;
import kr.kro.airbob.core.domain.coupon.MemberCouponProjection;
import kr.kro.airbob.core.domain.coupon.MemberCouponStatus;
import kr.kro.airbob.core.domain.coupon.QMemberCouponProjection;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class MemberCouponRepositoryImpl implements MemberCouponRepositoryCustom {

	private final JPAQueryFactory queryFactory;

	@Override
	public Slice<MemberCouponProjection> findByMemberIdWithCursor(
		Long memberId,
		Long lastId,
		LocalDateTime lastCreatedAt,
		MemberCouponFilterType filterType,
		LocalDateTime now,
		Pageable pageable) {
		EnumExpression<MemberCouponStatus> status = buildStatusExpression(now);
		List<MemberCouponProjection> content = queryFactory
			.select(new QMemberCouponProjection(
				memberCoupon.id, memberCoupon.createdAt,
				coupon.id, coupon.name, coupon.description, coupon.discountType, coupon.discountValue,
				coupon.minPaymentPrice, coupon.maxDiscountAmount, coupon.usableFrom, coupon.usableUntil,
				status))
			.from(memberCoupon)
			.join(memberCoupon.coupon, coupon)
			.where(
				memberCoupon.member.id.eq(memberId),
				buildStatusFilter(status, filterType),
				cursorCondition(lastId, lastCreatedAt))
			.orderBy(memberCoupon.createdAt.desc(), memberCoupon.id.desc())
			.limit((long)pageable.getPageSize() + 1)
			.fetch();

		boolean hasNext = content.size() > pageable.getPageSize();
		if (hasNext) {
			content.remove(pageable.getPageSize());
		}
		return new SliceImpl<>(content, pageable, hasNext);
	}

	/**
	 * 보유 쿠폰의 상태를 정하는 유일한 식, 목록에 싣는 상태와 필터가 함께 사용
	 * 위에서부터 먼저 맞는 조건을 적용
	 * CASE만으로는 Hibernate가 결과의 형을 정하지 못해 필터의 상태와 비교할 수 없으므로 cast로 형을 알림
	 */
	private EnumExpression<MemberCouponStatus> buildStatusExpression(LocalDateTime now) {
		EnumExpression<MemberCouponStatus> status = new CaseBuilder()
			.when(memberCoupon.used.isTrue()).then(MemberCouponStatus.USED)
			.when(coupon.usableUntil.loe(now)).then(MemberCouponStatus.EXPIRED)
			.when(coupon.usableFrom.gt(now)).then(MemberCouponStatus.UPCOMING)
			.otherwise(MemberCouponStatus.AVAILABLE);
		return Expressions.enumTemplate(
			MemberCouponStatus.class, "cast({0} as " + MemberCouponStatus.class.getName() + ")", status);
	}

	private BooleanExpression buildStatusFilter(
		EnumExpression<MemberCouponStatus> status, MemberCouponFilterType filterType) {
		return filterType == null ? null : status.in(filterType.getStatuses());
	}

	private BooleanExpression cursorCondition(Long lastId, LocalDateTime lastCreatedAt) {
		if (lastId == null || lastCreatedAt == null) {
			return null;
		}
		return memberCoupon.createdAt.lt(lastCreatedAt)
			.or(memberCoupon.createdAt.eq(lastCreatedAt).and(memberCoupon.id.lt(lastId)));
	}
}
