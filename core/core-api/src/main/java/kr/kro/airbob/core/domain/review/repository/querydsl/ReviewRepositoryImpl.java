package kr.kro.airbob.core.domain.review.repository.querydsl;

import static kr.kro.airbob.core.domain.member.QMember.*;
import static kr.kro.airbob.core.domain.review.QReview.*;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;

import com.querydsl.core.types.OrderSpecifier;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.impl.JPAQueryFactory;

import kr.kro.airbob.core.domain.review.QReviewItem;
import kr.kro.airbob.core.domain.review.ReviewItem;
import kr.kro.airbob.core.domain.review.ReviewSortType;
import kr.kro.airbob.core.domain.review.ReviewStatus;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class ReviewRepositoryImpl implements ReviewRepositoryCustom {

	private final JPAQueryFactory jpaQueryFactory;

	@Override
	public Slice<ReviewItem> findByAccommodationIdAndStatusWithCursor(
		Long accommodationId, ReviewStatus status, Long lastId,
		LocalDateTime lastCreatedAt, Integer lastRating, ReviewSortType sortType, Pageable pageable) {

		List<ReviewItem> content = jpaQueryFactory
			.select(new QReviewItem(
				review.id,
				review.rating,
				review.content,
				review.createdAt,
				member.nickname,
				member.thumbnailImageUrl,
				member.status))
			.from(review)
			.join(review.author, member)
			.where(
				review.accommodation.id.eq(accommodationId),
				review.status.eq(status),
				getCursorCondition(lastId, lastCreatedAt, lastRating, sortType))
			.orderBy(getOrderSpecifiers(sortType))
			.limit(pageable.getPageSize() + 1)
			.fetch();

		boolean hasNext = content.size() > pageable.getPageSize();
		if (hasNext) {
			content.removeLast();
		}

		return new SliceImpl<>(content, pageable, hasNext);
	}

	/** 커서가 가리키는 리뷰의 다음부터, 커서의 시각과 평점은 풀 때 검사해 항상 있음(ReviewCursorData) */
	private BooleanExpression getCursorCondition(
		Long lastId,
		LocalDateTime lastCreatedAt,
		Integer lastRating,
		ReviewSortType sortType) {

		if (lastId == null) {
			return null;
		}

		BooleanExpression afterInLatestOrder = review.createdAt.lt(lastCreatedAt)
			.or(review.createdAt.eq(lastCreatedAt)
				.and(review.id.lt(lastId)));
		return switch (sortType) {
			case LATEST -> afterInLatestOrder;
			case HIGHEST_RATING -> review.rating.lt(lastRating)
				.or(review.rating.eq(lastRating).and(afterInLatestOrder));
			case LOWEST_RATING -> review.rating.gt(lastRating)
				.or(review.rating.eq(lastRating).and(afterInLatestOrder));
		};
	}

	private OrderSpecifier<?>[] getOrderSpecifiers(ReviewSortType sortType) {
		return switch (sortType) {
			case LATEST -> new OrderSpecifier[] {review.createdAt.desc(), review.id.desc()};
			case HIGHEST_RATING ->
				new OrderSpecifier[] {review.rating.desc(), review.createdAt.desc(), review.id.desc()};
			case LOWEST_RATING ->
				new OrderSpecifier[] {review.rating.asc(), review.createdAt.desc(), review.id.desc()};
		};
	}
}
