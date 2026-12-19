package kr.kro.airbob.core.domain.accommodation;

import java.time.LocalTime;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.domain.accommodation.AccommodationLocationResolver.ResolvedLocation;
import kr.kro.airbob.core.domain.accommodation.AccommodationWriter.AmenityChange;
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

	/** 호스트의 빈 숙소를 만들고 숙소 ID 반환 */
	@Transactional
	public Long createAccommodation(Long memberId) {
		Member member = memberReader.readActive(memberId);

		return accommodationWriter.create(member).getId();
	}

	/**
	 * 보낸 항목만 바꾸는 숙소 수정
	 * 소유 확인과 코드 검증 뒤, 새 주소의 좌표를 트랜잭션과 숙소 행 잠금 밖에서 찾고 잠근 뒤 저장
	 * 좌표를 찾는 외부 호출이 숙소 행을 잡고 있지 않아 그동안의 체크아웃(FOR SHARE NOWAIT)을 막지 않음
	 * 잠그기 전 확인 때는 좌표가 필요 없었는데 그사이 다른 요청이 주소를 바꿔 필요해지면 잠근 채로 찾음
	 * 잠금 밖 조회의 실패도 잠근 뒤 소유와 좌표 필요 여부를 다시 확인하고 여전히 필요할 때만 응답
	 * 유형·편의시설 코드는 잠금 밖에서 캐시로 한 번, 잠근 뒤 좌표를 찾은 다음 저장 직전에 DB 행을 공유 잠금으로 읽어 다시 검사
	 * 재검사와 관리자 비활성화가 겹치면 먼저 행을 잠근 쪽이 끝날 때까지 다른 쪽이 기다림(숙소가 먼저면 확인한 코드로 저장, 관리자가 먼저면 거절)
	 */
	public void updateAccommodation(Long accommodationId, AccommodationUpdate update, Long memberId) {
		boolean locationExpected = readOnly(() -> locationResolver.needsResolution(
			accommodationReader.readOwned(accommodationId, memberId), update.address()));
		// 좌표를 찾기 전에 잘못된 코드를 빨리 거절
		accommodationValidator.validateType(update.patch().type());
		accommodationValidator.normalizeAmenities(update.amenities());
		Supplier<ResolvedLocation> preparedLocation = locationExpected ? prepareLocation(update.address()) : null;

		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			Accommodation accommodation = accommodationReader.readOwnedForUpdate(accommodationId, memberId);
			ResolvedLocation resolvedLocation = null;
			if (locationResolver.needsResolution(accommodation, update.address())) {
				resolvedLocation = preparedLocation != null
					? preparedLocation.get() : locationResolver.resolve(update.address());
			}
			// 첫 검사 뒤 좌표 조회(잠금 안 재조회 포함) 중에 비활성화된 코드를 저장 직전에 다시 거절
			accommodationValidator.validateTypeBeforeSave(update.patch().type());
			Map<String, Integer> amenityCountMap = accommodationValidator.normalizeAmenitiesBeforeSave(
				update.amenities());
			update(accommodation, update, amenityCountMap, resolvedLocation);
		});
	}

	// 잠금 밖에서 찾은 위치, 실패도 바로 던지지 않고 꺼낼 때 던짐
	private Supplier<ResolvedLocation> prepareLocation(NewAddress address) {
		try {
			ResolvedLocation location = locationResolver.resolve(address);
			return () -> location;
		} catch (CoreException exception) {
			return () -> {
				throw exception;
			};
		}
	}

	// 바뀐 값이 없으면 이력과 이벤트를 남기지 않음
	// 검색 문서에 없는 값(체크아웃 시간, 편의시설 개수)만 바뀌면 검색 갱신 없이 상세 캐시만 비움
	private void update(Accommodation accommodation, AccommodationUpdate update,
		Map<String, Integer> amenityCountMap, ResolvedLocation resolvedLocation) {
		String previousTimeZoneId = accommodation.getTimeZoneId();
		LocalTime previousCheckInTime = accommodation.getCheckInTime();
		AccommodationPatch patch = update.patch();

		accommodationValidator.validateTurnoverTimes(accommodation, patch);
		accommodationValidator.validateScheduleChange(accommodation, patch, resolvedLocation);
		boolean searchDocumentChanged = accommodation.updateAccommodation(patch);
		boolean turnoverTimesChanged = accommodation.updateTurnoverTimes(patch.checkInTime(), patch.checkOutTime());
		// 체크인 시각은 오늘 체크인 검색의 마감 판정에 쓰는 검색 문서 값
		searchDocumentChanged |= !Objects.equals(previousCheckInTime, accommodation.getCheckInTime());
		searchDocumentChanged |= accommodationWriter.updateLocation(accommodation, resolvedLocation);
		searchDocumentChanged |= accommodationWriter.updateOccupancyPolicy(accommodation, update.occupancyPolicy());
		AmenityChange amenityChange = accommodationWriter.replaceAmenities(accommodation, amenityCountMap);
		searchDocumentChanged |= amenityChange == AmenityChange.CODES;
		if (!searchDocumentChanged && !turnoverTimesChanged && amenityChange == AmenityChange.NONE) {
			return;
		}

		boolean published = accommodation.getStatus() == AccommodationStatus.PUBLISHED;
		if (published && !Objects.equals(previousTimeZoneId, accommodation.getTimeZoneId())) {
			inventorySeeder.seedCurrentHorizon(accommodation);
		}
		accommodationWriter.recordHistory(accommodation, ChangeType.UPDATE, "숙소 정보 수정");
		if (!published) {
			return;
		}
		if (searchDocumentChanged) {
			searchRefreshPublisher.requestRefresh(accommodation.getAccommodationUid());
		}
		cacheInvalidationPublisher.publish(accommodation.getId(),
			AccommodationDetailCacheInvalidationReason.ACCOMMODATION);
	}

	/** 진행 중이거나 예정된 예약이 없는 숙소의 논리 삭제 */
	public void deleteAccommodation(Long accommodationId, Long memberId) {
		changeOwned(accommodationId, memberId, accommodation -> {
			accommodationValidator.validateDeletable(accommodation);
			accommodationWriter.delete(accommodation);

			requestRefresh(accommodation);
		});
	}

	/**
	 * 요건을 검사하고 재고를 준비한 뒤 게시
	 * 이미 게시된 숙소는 요건 검사와 빠진 재고 준비만 하고 이력·이벤트 없음
	 */
	public void publishAccommodation(Long accommodationId, Long memberId) {
		changeOwned(accommodationId, memberId, accommodation -> {
			accommodationValidator.validateForPublishing(accommodation);
			inventorySeeder.seedCurrentHorizon(accommodation);
			if (accommodation.getStatus() == AccommodationStatus.PUBLISHED) {
				return;
			}
			accommodationWriter.publish(accommodation);

			requestRefresh(accommodation);
		});
	}

	/**
	 * 게시 숙소의 게시 중단, 기존 예약은 그대로
	 * 이미 게시 중단한 숙소는 아무것도 바꾸지 않음, 초안은 ACCOMMODATION_NOT_PUBLISHED
	 */
	public void unpublishAccommodation(Long accommodationId, Long memberId) {
		changeOwned(accommodationId, memberId, accommodation -> {
			if (accommodation.getStatus() == AccommodationStatus.UNPUBLISHED) {
				return;
			}
			if (accommodation.getStatus() != AccommodationStatus.PUBLISHED) {
				throw new CoreException(ErrorType.ACCOMMODATION_NOT_PUBLISHED);
			}

			accommodationWriter.unpublish(accommodation);

			requestRefresh(accommodation);
		});
	}

	// 검색 갱신과 상세 캐시 비우기 요청을 같은 트랜잭션의 outbox에 기록
	private void requestRefresh(Accommodation accommodation) {
		searchRefreshPublisher.requestRefresh(accommodation.getAccommodationUid());
		cacheInvalidationPublisher.publish(
			accommodation.getId(), AccommodationDetailCacheInvalidationReason.ACCOMMODATION);
	}

	/**
	 * 소유 확인과 변경을 트랜잭션 둘로 나눠 실행
	 * 먼저 읽기 전용 트랜잭션에서 잠금 없이 소유를 확인해, 남의 숙소 요청이 숙소 행을 잠그지 않음(체크아웃의 FOR SHARE NOWAIT를 막지 않음)
	 * 변경 트랜잭션은 따로 열어 첫 조회가 숙소 행 잠금, 잠금을 기다린 뒤에 RR 스냅샷이 생겨 예약 보호 검사의 후보 조회가 그사이 커밋된 예약까지 봄
	 * 같은 트랜잭션에서 잠금 없는 조회를 먼저 하면 스냅샷이 잠금 대기 전에 생겨 그 예약을 놓침
	 * 후보 예약의 상태는 예약 행을 기본 키로 FOR SHARE 잠가, 커밋 전인 결제 진입 같은 변경을 기다린 뒤 최신 값으로 판단
	 */
	private void changeOwned(Long accommodationId, Long memberId, Consumer<Accommodation> change) {
		if (!readOnly(() -> accommodationReader.existsOwned(accommodationId, memberId))) {
			throw new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND);
		}
		new TransactionTemplate(transactionManager).executeWithoutResult(
			status -> change.accept(accommodationReader.readOwnedForUpdate(accommodationId, memberId)));
	}

	private boolean readOnly(Supplier<Boolean> query) {
		TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
		readOnly.setReadOnly(true);
		return Boolean.TRUE.equals(readOnly.execute(status -> query.get()));
	}
}
