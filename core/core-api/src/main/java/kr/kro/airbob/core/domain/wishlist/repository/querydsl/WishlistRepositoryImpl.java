package kr.kro.airbob.core.domain.wishlist.repository.querydsl;

import static kr.kro.airbob.core.domain.wishlist.QWishlist.*;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;

import com.querydsl.core.types.Expression;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.Expressions;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;

import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.QAccommodation;
import kr.kro.airbob.core.domain.wishlist.QWishlistAccommodation;
import kr.kro.airbob.core.domain.wishlist.QWishlistSummary;
import kr.kro.airbob.core.domain.wishlist.WishlistStatus;
import kr.kro.airbob.core.domain.wishlist.WishlistSummary;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class WishlistRepositoryImpl implements WishlistRepositoryCustom {

	private final JPAQueryFactory queryFactory;

	/**
	 * 회원의 목록 한 페이지
	 * 숙소 수와 요청한 숙소의 연결 ID는 게시된 숙소만 세는 하위 쿼리, 표지는 비워 두고 WishlistReader가 채움
	 */
	@Override
	public Slice<WishlistSummary> findSummariesByMemberIdAndStatusWithCursor(Long memberId,
		WishlistStatus status, Long lastId, LocalDateTime lastCreatedAt, Long accommodationId, Pageable pageable) {
		List<WishlistSummary> content = queryFactory
			.select(new QWishlistSummary(wishlist.id, wishlist.name, wishlist.createdAt, selectPublishedCount(),
				Expressions.nullExpression(String.class), selectPublishedLinkId(accommodationId)))
			.from(wishlist)
			.where(wishlist.member.id.eq(memberId), wishlist.status.eq(status), cursorCondition(lastId, lastCreatedAt))
			.orderBy(wishlist.createdAt.desc(), wishlist.id.desc())
			.limit(pageable.getPageSize() + 1)
			.fetch();

		boolean hasNext = content.size() > pageable.getPageSize();
		if (hasNext) {
			content.remove(pageable.getPageSize());
		}
		return new SliceImpl<>(content, pageable, hasNext);
	}

	private Expression<Long> selectPublishedCount() {
		QWishlistAccommodation counted = new QWishlistAccommodation("counted");
		QAccommodation countedAccommodation = new QAccommodation("countedAccommodation");
		return JPAExpressions.select(counted.count())
			.from(counted)
			.join(counted.accommodation, countedAccommodation)
			.where(counted.wishlist.id.eq(wishlist.id),
				countedAccommodation.status.eq(AccommodationStatus.PUBLISHED));
	}

	// UNIQUE(wishlist_id, accommodation_id)로 목록마다 최대 한 건
	private Expression<Long> selectPublishedLinkId(Long accommodationId) {
		if (accommodationId == null) {
			return Expressions.nullExpression(Long.class);
		}
		QWishlistAccommodation saved = new QWishlistAccommodation("saved");
		QAccommodation savedAccommodation = new QAccommodation("savedAccommodation");
		return JPAExpressions.select(saved.id)
			.from(saved)
			.join(saved.accommodation, savedAccommodation)
			.where(saved.wishlist.id.eq(wishlist.id), savedAccommodation.id.eq(accommodationId),
				savedAccommodation.status.eq(AccommodationStatus.PUBLISHED));
	}

	private BooleanExpression cursorCondition(Long lastId, LocalDateTime lastCreatedAt) {
		if (lastId == null || lastCreatedAt == null) {
			return null; // 첫 페이지 조회 시 커서 조건 X
		}
		// createdAt < lastCreatedAt OR (createdAt = lastCreatedAt AND id < lastId)
		return wishlist.createdAt.lt(lastCreatedAt)
			.or(wishlist.createdAt.eq(lastCreatedAt)
				.and(wishlist.id.lt(lastId)));
	}
}
