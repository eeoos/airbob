package kr.kro.airbob.core.domain.accommodation;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.accommodation.repository.AccommodationImageRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/** 숙소 이미지 조회 구현 컴포넌트 */
@Component
@RequiredArgsConstructor
public class AccommodationImageReader {

	private final AccommodationImageRepository accommodationImageRepository;

	/**
	 * 이미지
	 * 없으면 IMAGE_NOT_FOUND
	 * 어느 숙소의 이미지인지는 호출하는 쪽이 확인
	 */
	public AccommodationImage readById(Long imageId) {
		return accommodationImageRepository.findById(imageId)
			.orElseThrow(() -> new CoreException(ErrorType.IMAGE_NOT_FOUND));
	}

	public long countByAccommodationId(Long accommodationId) {
		return accommodationImageRepository.countByAccommodationId(accommodationId);
	}
}
