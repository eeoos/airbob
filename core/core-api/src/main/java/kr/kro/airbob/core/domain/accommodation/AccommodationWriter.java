package kr.kro.airbob.core.domain.accommodation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.accommodation.AccommodationLocationResolver.ResolvedLocation;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationAmenityRepository;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationHistoryRepository;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.accommodation.repository.AddressRepository;
import kr.kro.airbob.core.domain.accommodation.repository.OccupancyPolicyRepository;
import kr.kro.airbob.core.domain.accommodation.repository.projection.AccommodationAmenityProjection;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.support.persistence.history.ChangeType;
import kr.kro.airbob.core.support.persistence.history.HistoryConstants;
import lombok.RequiredArgsConstructor;

/**
 * 숙소 변경 구현 컴포넌트
 * 상태 변경마다 숙소 이력(SCD2) 기록: 직전 현재 행을 닫고 새 스냅샷 저장
 */
@Component
@RequiredArgsConstructor
public class AccommodationWriter {

	private final AccommodationRepository accommodationRepository;
	private final AccommodationHistoryRepository accommodationHistoryRepository;
	private final AddressRepository addressRepository;
	private final OccupancyPolicyRepository occupancyPolicyRepository;
	private final AccommodationAmenityRepository accommodationAmenityRepository;
	private final Clock clock;

	/** 호스트의 빈 숙소를 만들고 생성 이력 기록 */
	public Accommodation create(Member host) {
		Accommodation accommodation = Accommodation.createAccommodation(host);
		Accommodation savedAccommodation = accommodationRepository.save(accommodation);

		recordHistory(savedAccommodation, ChangeType.CREATE, "숙소 생성");
		return savedAccommodation;
	}

	/**
	 * 새 주소를 저장하고 숙소의 주소와 시간대 변경
	 * 위치가 그대로면(null) 변경 없음
	 * 바꿨으면 true
	 */
	public boolean updateLocation(Accommodation accommodation, ResolvedLocation resolvedLocation) {
		if (resolvedLocation == null) {
			return false;
		}

		Address savedAddress = addressRepository.save(resolvedLocation.address());
		accommodation.updateLocation(savedAddress, resolvedLocation.timeZone());
		return true;
	}

	/**
	 * 인원 정책 교체
	 * 정책이 없던 숙소면 새로 저장해 연결, null이면 유지
	 * 값이 바뀌었으면 true
	 */
	public boolean updateOccupancyPolicy(Accommodation accommodation, NewOccupancyPolicy occupancyPolicy) {
		if (occupancyPolicy == null) {
			return false;
		}

		OccupancyPolicy currentPolicy = accommodation.getOccupancyPolicy();
		if (currentPolicy == null) {
			OccupancyPolicy newPolicy = OccupancyPolicy.createOccupancyPolicy(occupancyPolicy);
			OccupancyPolicy savedPolicy = occupancyPolicyRepository.save(newPolicy);
			accommodation.updateOccupancyPolicy(savedPolicy);
			return true;
		}
		return currentPolicy.update(occupancyPolicy);
	}

	/**
	 * 편의시설을 코드별 개수로 전체 교체
	 * null이면 유지, 빈 맵이면 모두 삭제, 저장된 코드별 개수와 같으면 행을 건드리지 않음
	 * 바뀐 범위 반환(코드 구성은 그대로이고 개수만 바뀌었는지 구분)
	 */
	public AmenityChange replaceAmenities(Accommodation accommodation, Map<String, Integer> amenityCountMap) {
		if (amenityCountMap == null) {
			return AmenityChange.NONE;
		}
		// 같은 코드가 여러 행인 옛 데이터는 개수를 합쳐 비교
		Map<String, Integer> currentCountMap = accommodationAmenityRepository
			.findDetailAmenitiesByAccommodationId(accommodation.getId()).stream()
			.collect(Collectors.toMap(AccommodationAmenityProjection::type, AccommodationAmenityProjection::count,
				Integer::sum));
		if (currentCountMap.equals(amenityCountMap)) {
			return AmenityChange.NONE;
		}

		accommodationAmenityRepository.deleteByAccommodationIdInBulk(accommodation.getId());

		if (!amenityCountMap.isEmpty()) {
			List<AccommodationAmenity> accommodationAmenityList = amenityCountMap.entrySet().stream()
				.map(entry -> AccommodationAmenity.createAccommodationAmenity(
					accommodation, entry.getKey(), entry.getValue()))
				.toList();

			accommodationAmenityRepository.saveAll(accommodationAmenityList);
		}
		return currentCountMap.keySet().equals(amenityCountMap.keySet())
			? AmenityChange.COUNTS_ONLY : AmenityChange.CODES;
	}

	/** 편의시설 교체로 바뀐 범위 */
	public enum AmenityChange {
		NONE,
		COUNTS_ONLY,
		CODES
	}

	public void delete(Accommodation accommodation) {
		accommodation.delete();
		recordHistory(accommodation, ChangeType.DELETE, "숙소 삭제");
	}

	public void publish(Accommodation accommodation) {
		accommodation.publish();
		recordHistory(accommodation, ChangeType.STATUS_CHANGE, "숙소 게시");
	}

	public void unpublish(Accommodation accommodation) {
		accommodation.unpublish();
		recordHistory(accommodation, ChangeType.STATUS_CHANGE, "숙소 게시 중단");
	}

	/** 미뤄 둔 숙소 변경(숙소 행 UPDATE, 이력 닫기 등)을 커밋 전에 DB로 보내, 거절되면 여기서 실패 */
	public void flush() {
		accommodationRepository.flush();
	}

	public void recordHistory(Accommodation accommodation, ChangeType changeType, String reason) {
		LocalDateTime changedAt = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
		accommodationHistoryRepository.findByAccommodationIdAndValidTo(
			accommodation.getId(), HistoryConstants.FOREVER).ifPresent(current -> current.close(changedAt));
		accommodationHistoryRepository.save(
			AccommodationHistory.of(accommodation, changeType, reason, changedAt));
	}
}
