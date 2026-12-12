package kr.kro.airbob.core.domain.accommodation;

import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.domain.accommodation.AccommodationLocationResolver.ResolvedLocation;
import kr.kro.airbob.core.domain.accommodation.cache.AccommodationDetailCacheInvalidationReason;
import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationInventorySeeder;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationSearchRefreshRequester;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.persistence.history.ChangeType;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AccommodationCommandService {

	private final AccommodationReader accommodationReader;
	private final AccommodationWriter accommodationWriter;
	private final AccommodationValidator accommodationValidator;
	private final AccommodationLocationResolver locationResolver;
	private final MemberReader memberReader;
	private final AccommodationSearchRefreshRequester searchRefreshPublisher;
	private final AccommodationDetailCacheInvalidationPublisher cacheInvalidationPublisher;
	private final AccommodationInventorySeeder inventorySeeder;
	private final PlatformTransactionManager transactionManager;

	/** 호스트의 빈 숙소를 만들고 숙소 ID를 돌려준다. */
	@Transactional
	public Long createAccommodation(Long memberId) {
		Member member = memberReader.readActive(memberId);

		return accommodationWriter.create(member).getId();
	}

	public void updateAccommodation(Long accommodationId, AccommodationUpdate update, Long memberId) {
		changeOwned(accommodationId, memberId, accommodation -> update(accommodation, update));
	}

	private void update(Accommodation accommodation, AccommodationUpdate update) {
		Long accommodationId = accommodation.getId();
		String previousTimeZoneId = accommodation.getTimeZoneId();
		AccommodationPatch patch = update.patch();

		accommodationValidator.validateType(patch.type());
		accommodationValidator.validateTurnoverTimes(accommodation, patch);
		Map<String, Integer> amenityCountMap = accommodationValidator.countAmenities(update.amenities());
		ResolvedLocation resolvedLocation = locationResolver.resolve(accommodation, update.address());
		accommodationValidator.validateTemporalSettingsChange(accommodation, patch, resolvedLocation);
		accommodation.updateAccommodation(patch);
		accommodationWriter.updateLocation(accommodation, resolvedLocation);
		accommodationWriter.updateOccupancyPolicy(accommodation, update.occupancyPolicy());
		accommodationWriter.replaceAmenities(accommodation, amenityCountMap);
		if (accommodation.getStatus() == AccommodationStatus.PUBLISHED
			&& !Objects.equals(previousTimeZoneId, accommodation.getTimeZoneId())) {
			inventorySeeder.seedCurrentHorizon(accommodation);
		}

		accommodationWriter.recordHistory(accommodation, ChangeType.UPDATE, "숙소 정보 수정");

		if (accommodation.getStatus() == AccommodationStatus.PUBLISHED) {
			searchRefreshPublisher.requestRefresh(accommodation.getAccommodationUid());
		}

		cacheInvalidationPublisher.publish(
			accommodationId, AccommodationDetailCacheInvalidationReason.ACCOMMODATION);
	}

	public void deleteAccommodation(Long accommodationId, Long memberId) {
		changeOwned(accommodationId, memberId, accommodation -> {
			accommodationWriter.delete(accommodation);

			searchRefreshPublisher.requestRefresh(accommodation.getAccommodationUid());
			cacheInvalidationPublisher.publish(
				accommodationId, AccommodationDetailCacheInvalidationReason.ACCOMMODATION);
		});
	}

	public void publishAccommodation(Long accommodationId, Long memberId) {
		changeOwned(accommodationId, memberId, accommodation -> {
			accommodationValidator.validateForPublishing(accommodation);
			inventorySeeder.seedCurrentHorizon(accommodation);
			accommodationWriter.publish(accommodation);

			searchRefreshPublisher.requestRefresh(accommodation.getAccommodationUid());
			cacheInvalidationPublisher.publish(
				accommodationId, AccommodationDetailCacheInvalidationReason.ACCOMMODATION);
		});
	}

	public void unpublishAccommodation(Long accommodationId, Long memberId) {
		changeOwned(accommodationId, memberId, accommodation -> {
			if (accommodation.getStatus() != AccommodationStatus.PUBLISHED) {
				throw new CoreException(ErrorType.ACCOMMODATION_NOT_PUBLISHED);
			}

			accommodationWriter.unpublish(accommodation);

			searchRefreshPublisher.requestRefresh(accommodation.getAccommodationUid());
			cacheInvalidationPublisher.publish(
				accommodationId, AccommodationDetailCacheInvalidationReason.ACCOMMODATION);
		});
	}

	/**
	 * 소유 확인과 변경을 트랜잭션 둘로 나눠 실행
	 * 먼저 읽기 전용 트랜잭션에서 잠금 없이 소유를 확인해, 남의 숙소 요청이 숙소 행을 잠그지 않음(체크아웃의 FOR SHARE NOWAIT를 막지 않음)
	 * 변경 트랜잭션은 따로 열어 첫 조회가 숙소 행 잠금, 잠금을 기다린 뒤에 RR 스냅샷이 생겨 미래 예약 확인 같은 일반 조회가 그사이 커밋된 예약을 봄
	 * 같은 트랜잭션에서 잠금 없는 조회를 먼저 하면 스냅샷이 잠금 대기 전에 생겨 그 예약을 놓침
	 */
	private void changeOwned(Long accommodationId, Long memberId, Consumer<Accommodation> change) {
		TransactionTemplate ownershipCheck = new TransactionTemplate(transactionManager);
		ownershipCheck.setReadOnly(true);
		ownershipCheck.executeWithoutResult(status -> {
			if (!accommodationReader.existsOwned(accommodationId, memberId)) {
				throw new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND);
			}
		});
		new TransactionTemplate(transactionManager).executeWithoutResult(
			status -> change.accept(accommodationReader.readOwnedForUpdate(accommodationId, memberId)));
	}
}
