package kr.kro.airbob.core.domain.search;

import java.util.UUID;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 숙소의 지금 상태를 검색 문서에 반영
 * 게시 숙소면 문서를 쓰고 아니면 지움, 둘 다 스냅샷의 검색 번호로 써서 더 새 번호의 문서가 있으면 건너뜀
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AccommodationIndexingService {

	private final AccommodationDocumentWriter documentWriter;
	private final AccommodationSearchSnapshotReader snapshotReader;

	public void refreshAccommodationIndex(UUID accommodationUid) {
		AccommodationSearchSnapshot snapshot = snapshotReader.read(accommodationUid);
		if (snapshot.document().isPresent()) {
			if (documentWriter.save(snapshot.document().get(), snapshot.version())) {
				log.info("[ES-INDEX] Indexed accommodation {} at version {}", accommodationUid, snapshot.version());
				return;
			}
			log.info("[ES-INDEX] Skipped stale indexing of accommodation {} at version {}", accommodationUid,
				snapshot.version());
			return;
		}
		if (documentWriter.delete(accommodationUid, snapshot.version())) {
			log.info("[ES-INDEX] Removed unsearchable accommodation {} at version {}", accommodationUid,
				snapshot.version());
			return;
		}
		log.info("[ES-INDEX] Skipped stale removal of accommodation {} at version {}", accommodationUid,
			snapshot.version());
	}
}
