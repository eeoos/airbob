package kr.kro.airbob.core.domain.search;

import java.util.UUID;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 숙소의 지금 상태를 검색 문서에 반영
 * 게시 숙소는 전체 문서, 게시 중단·삭제 숙소는 숨김 문서로 덮어씀
 * 스냅샷의 검색 번호로 써서 더 새 번호의 문서가 있으면 건너뜀
 * 숙소 행이 없는 UID는 쓰지 않음
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AccommodationIndexingService {

	private final AccommodationDocumentWriter documentWriter;
	private final AccommodationSearchSnapshotReader snapshotReader;

	public void refreshAccommodationIndex(UUID accommodationUid) {
		AccommodationSearchSnapshot snapshot = snapshotReader.read(accommodationUid);
		if (snapshot.document().isEmpty()) {
			log.warn("[ES-INDEX] Skipped indexing of missing accommodation {}", accommodationUid);
			return;
		}
		AccommodationDocument document = snapshot.document().get();
		if (documentWriter.save(document, snapshot.version())) {
			log.info("[ES-INDEX] Indexed accommodation {} as {} at version {}", accommodationUid, document.status(),
				snapshot.version());
			return;
		}
		log.info("[ES-INDEX] Skipped stale indexing of accommodation {} at version {}", accommodationUid,
			snapshot.version());
	}
}
