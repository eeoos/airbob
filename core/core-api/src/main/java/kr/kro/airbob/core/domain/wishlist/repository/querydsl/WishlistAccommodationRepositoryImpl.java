package kr.kro.airbob.core.domain.wishlist.repository.querydsl;

import static kr.kro.airbob.core.domain.accommodation.QAccommodation.*;
import static kr.kro.airbob.core.domain.accommodation.QAccommodationReviewSummary.*;
import static kr.kro.airbob.core.domain.accommodation.QAddress.*;
import static kr.kro.airbob.core.domain.member.QMember.*;
import static kr.kro.airbob.core.domain.wishlist.QWishlist.*;
import static kr.kro.airbob.core.domain.wishlist.QWishlistAccommodation.*;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;

import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAQueryFactory;

import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.wishlist.QWishlistAccommodationItem;
import kr.kro.airbob.core.domain.wishlist.WishlistAccommodationItem;
import kr.kro.airbob.core.domain.wishlist.WishlistStatus;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class WishlistAccommodationRepositoryImpl implements WishlistAccommodationRepositoryCustom {

	private final JPAQueryFactory queryFactory;

	@Override
	public Slice<WishlistAccommodationItem> findAccommodationsInWishlist(Long wishlistId,
		Long lastId, LocalDateTime lastCreatedAt, Pageable pageable) {

		JPAQuery<WishlistAccommodationItem> query = queryFactory
			.select(new QWishlistAccommodationItem(
				wishlistAccommodation.id,
				wishlistAccommodation.memo,
				accommodation.id,
				accommodation.name,
				accommodation.thumbnailUrl,
				address.country,
				address.state,
				address.city,
				address.district,
				accommodationReviewSummary.averageRating,
				accommodationReviewSummary.totalReviewCount,
				wishlistAccommodation.createdAt))
			.from(wishlistAccommodation)
			.join(wishlistAccommodation.accommodation, accommodation)
			.join(accommodation.address, address)
			.leftJoin(accommodationReviewSummary)
			.on(accommodationReviewSummary.accommodationId.eq(accommodation.id));
		List<WishlistAccommodationItem> content = query.where(
			wishlistAccommodation.wishlist.id.eq(wishlistId),
			accommodation.status.eq(AccommodationStatus.PUBLISHED),
			toCursorCondition(lastId, lastCreatedAt))
			.orderBy(wishlistAccommodation.createdAt.desc(), wishlistAccommodation.id.desc())
			.limit(pageable.getPageSize() + 1)
			.fetch();

		boolean hasNext = content.size() > pageable.getPageSize();
		if (hasNext) {
			content.remove(pageable.getPageSize());
		}

		return new SliceImpl<>(content, pageable, hasNext);
	}

	@Override
	public Set<Long> findAccommodationIdsByMemberIdAndAccommodationIds(Long memberId, List<Long> accommodationIds) {
		List<Long> result = queryFactory
			.select(wishlistAccommodation.accommodation.id)
			.from(wishlistAccommodation)
			.join(wishlistAccommodation.wishlist, wishlist)
			.join(wishlist.member, member)
			.join(wishlistAccommodation.accommodation, accommodation)
			.where(
				member.id.eq(memberId),
				wishlist.status.eq(WishlistStatus.ACTIVE),
				accommodation.id.in(accommodationIds),
				accommodation.status.eq(AccommodationStatus.PUBLISHED))
			.fetch();

		return new HashSet<>(result);
	}

	private BooleanExpression toCursorCondition(Long lastId, LocalDateTime lastCreatedAt) {
		if (lastId == null || lastCreatedAt == null) {
			return null;
		}

		return wishlistAccommodation.createdAt.lt(lastCreatedAt)
			.or(wishlistAccommodation.createdAt.eq(lastCreatedAt)
				.and(wishlistAccommodation.id.lt(lastId)));
	}
}
