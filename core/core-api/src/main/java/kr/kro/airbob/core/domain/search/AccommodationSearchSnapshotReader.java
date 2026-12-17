package kr.kro.airbob.core.domain.search;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.search.repository.AccommodationSearchVersionRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * 숙소 검색 스냅샷 조회
 * 검색 번호와 문서를 한 읽기 전용 트랜잭션(MySQL 일관 읽기)에서 읽어, 번호가 같으면 문서 내용도 같음
 */
@Component
@RequiredArgsConstructor
public class AccommodationSearchSnapshotReader {

	private final AccommodationDocumentBuilder documentBuilder;
	private final AccommodationSearchVersionRepository versionRepository;

	@Transactional(readOnly = true)
	public AccommodationSearchSnapshot read(UUID accommodationUid) {
		long version = versionRepository.findById(accommodationUid)
			.map(AccommodationSearchVersion::getVersion)
			.orElse(0L);
		return new AccommodationSearchSnapshot(version, findPublished(accommodationUid));
	}

	private Optional<AccommodationDocument> findPublished(UUID accommodationUid) {
		try {
			AccommodationDocument document = documentBuilder.buildAccommodationDocument(accommodationUid);
			if (!AccommodationStatus.PUBLISHED.name().equals(document.status())) {
				return Optional.empty();
			}
			return Optional.of(document);
		} catch (CoreException exception) {
			if (exception.getErrorType() != ErrorType.ACCOMMODATION_NOT_FOUND) {
				throw exception;
			}
			return Optional.empty();
		}
	}
}
