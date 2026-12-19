package kr.kro.airbob.core.domain.accommodation.repository.querydsl;

import static kr.kro.airbob.core.domain.accommodation.QAccommodation.*;
import static kr.kro.airbob.core.domain.accommodation.QAccommodationReviewSummary.*;
import static kr.kro.airbob.core.domain.accommodation.QAddress.*;
import static kr.kro.airbob.core.domain.accommodation.QOccupancyPolicy.*;
import static kr.kro.airbob.core.domain.member.QMember.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;

import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAQueryFactory;

import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.HostAccommodationDetailProjection;
import kr.kro.airbob.core.domain.accommodation.HostAccommodationProjection;
import kr.kro.airbob.core.domain.accommodation.QHostAccommodationDetailProjection;
import kr.kro.airbob.core.domain.accommodation.QHostAccommodationProjection;
import kr.kro.airbob.core.domain.accommodation.QRecentlyViewedAccommodationProjection;
import kr.kro.airbob.core.domain.accommodation.RecentlyViewedAccommodationProjection;
import kr.kro.airbob.core.domain.accommodation.repository.projection.PublicAccommodationDetailProjection;
import kr.kro.airbob.core.domain.accommodation.repository.projection.QPublicAccommodationDetailProjection;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class AccommodationRepositoryImpl implements AccommodationRepositoryCustom {

	private final JPAQueryFactory jpaQueryFactory;

	@Override
	public Optional<Accommodation> findWithDetailsByAccommodationUid(UUID accommodationUid) {
		Accommodation result = jpaQueryFactory.selectFrom(accommodation)
			.leftJoin(accommodation.address, address).fetchJoin()
			.leftJoin(accommodation.occupancyPolicy, occupancyPolicy).fetchJoin()
			.where(accommodation.accommodationUid.eq(accommodationUid))
			.fetchOne();

		return Optional.ofNullable(result);
	}

	@Override
	public Optional<PublicAccommodationDetailProjection> findWithDetailsByAccommodationIdAndStatus(
		Long accommodationId,
		AccommodationStatus status) {
		JPAQuery<PublicAccommodationDetailProjection> query = jpaQueryFactory
			.select(new QPublicAccommodationDetailProjection(
				accommodation.id, accommodation.name, accommodation.description, accommodation.type,
				accommodation.basePrice, accommodation.currency, accommodation.checkInTime,
				accommodation.checkOutTime, accommodation.timeZoneId,
				address.country, address.state, address.city, address.district, address.latitude, address.longitude,
				member.id, member.nickname, member.thumbnailImageUrl, member.status,
				occupancyPolicy.maxOccupancy, occupancyPolicy.infantOccupancy, occupancyPolicy.petOccupancy,
				accommodationReviewSummary.totalReviewCount,
				accommodationReviewSummary.averageRating))
			.from(accommodation)
			.leftJoin(accommodation.address, address)
			.leftJoin(accommodation.occupancyPolicy, occupancyPolicy)
			.leftJoin(accommodation.member, member)
			.leftJoin(accommodationReviewSummary)
			.on(accommodationReviewSummary.accommodationId.eq(accommodation.id));
		return Optional.ofNullable(query.where(accommodation.id.eq(accommodationId)
			.and(accommodation.status.eq(status)))
			.fetchOne());
	}

	@Override
	public Slice<HostAccommodationProjection> findMyAccommodationsByHostIdWithCursor(Long hostId, Long lastId,
		LocalDateTime lastCreatedAt, AccommodationStatus status, Pageable pageable) {

		List<HostAccommodationProjection> content = jpaQueryFactory
			.select(new QHostAccommodationProjection(
				accommodation.id,
				accommodation.name,
				accommodation.thumbnailUrl,
				accommodation.status,
				accommodation.type,
				address.country,
				address.state,
				address.city,
				address.district,
				accommodation.createdAt))
			.from(accommodation)
			.leftJoin(accommodation.address, address)
			.where(
				accommodation.member.id.eq(hostId),
				accommodation.status.ne(AccommodationStatus.DELETED),
				buildAccommodationStatusFilter(status),
				cursorCondition(lastId, lastCreatedAt))
			.orderBy(accommodation.createdAt.desc(), accommodation.id.desc())
			.limit(pageable.getPageSize() + 1)
			.fetch();

		boolean hasNext = content.size() > pageable.getPageSize();
		if (hasNext) {
			content.remove(pageable.getPageSize());
		}

		return new SliceImpl<>(content, pageable, hasNext);
	}

	@Override
	public Optional<HostAccommodationDetailProjection> findWithDetailsByIdAndHostId(Long accommodationId, Long hostId) {
		HostAccommodationDetailProjection result = jpaQueryFactory
			.select(new QHostAccommodationDetailProjection(
				accommodation.id, accommodation.name, accommodation.description, accommodation.type,
				accommodation.basePrice, accommodation.currency, accommodation.checkInTime,
				accommodation.checkOutTime, accommodation.timeZoneId, accommodation.status,
				address.country, address.state, address.city, address.district, address.street,
				address.detail, address.postalCode,
				occupancyPolicy.maxOccupancy, occupancyPolicy.infantOccupancy, occupancyPolicy.petOccupancy))
			.from(accommodation)
			.leftJoin(accommodation.address, address)
			.leftJoin(accommodation.occupancyPolicy, occupancyPolicy)
			.where(
				accommodation.id.eq(accommodationId),
				accommodation.member.id.eq(hostId),
				accommodation.status.ne(AccommodationStatus.DELETED))
			.fetchOne();

		return Optional.ofNullable(result);
	}

	@Override
	public List<RecentlyViewedAccommodationProjection> findWithAddressAndReviewSummaryByIdInAndStatusNot(
		List<Long> accommodationIds, AccommodationStatus status) {
		JPAQuery<RecentlyViewedAccommodationProjection> query = jpaQueryFactory
			.select(new QRecentlyViewedAccommodationProjection(
				accommodation.id, accommodation.status, accommodation.name, accommodation.thumbnailUrl,
				address.country, address.state, address.city, address.district,
				accommodationReviewSummary.totalReviewCount,
				accommodationReviewSummary.averageRating))
			.from(accommodation)
			.leftJoin(accommodation.address, address)
			.leftJoin(accommodationReviewSummary)
			.on(accommodationReviewSummary.accommodationId.eq(accommodation.id));
		return query.where(
			accommodation.id.in(accommodationIds),
			accommodation.status.ne(status))
			.fetch();
	}

	private BooleanExpression buildAccommodationStatusFilter(AccommodationStatus status) {
		if (status == null) {
			return null;
		}

		return accommodation.status.eq(status);
	}

	private BooleanExpression cursorCondition(Long lastId, LocalDateTime lastCreatedAt) {
		if (lastId == null || lastCreatedAt == null) {
			return null;
		}

		return accommodation.createdAt.lt(lastCreatedAt)
			.or(accommodation.createdAt.eq(lastCreatedAt)
				.and(accommodation.id.lt(lastId)));
	}
}
