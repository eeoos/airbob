package kr.kro.airbob.core.domain.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
@DisplayName("숙소 색인 서비스 테스트")
class AccommodationIndexingServiceTest {

	private static final UUID ACCOMMODATION_UID = UUID.fromString("109cc081-b87d-4502-9a5e-7d7b65993056");
	private static final AccommodationDocument DOCUMENT = AccommodationDocument.builder()
		.id(ACCOMMODATION_UID.toString())
		.status("PUBLISHED")
		.build();

	@Mock
	private AccommodationDocumentWriter documentWriter;
	@Mock
	private AccommodationSearchSnapshotReader snapshotReader;
	@InjectMocks
	private AccommodationIndexingService service;

	@Test
	@DisplayName("DB 최신 스냅샷이 공개일 때 문서 전체를 스냅샷의 검색 번호로 덮어쓴다")
	void upsertsPublishedSnapshotAtItsVersion() {
		given(snapshotReader.read(ACCOMMODATION_UID))
			.willReturn(new AccommodationSearchSnapshot(7, Optional.of(DOCUMENT)));
		given(documentWriter.save(DOCUMENT, 7)).willReturn(true);

		service.refreshAccommodationIndex(ACCOMMODATION_UID);

		then(documentWriter).should().save(DOCUMENT, 7);
		then(documentWriter).should(never()).delete(any(), anyLong());
	}

	@Test
	@DisplayName("게시 중단과 삭제/누락은 모두 스냅샷의 검색 번호로 UID 문서 삭제로 수렴한다")
	void deletesAtItsVersionWhenCurrentSnapshotIsNotSearchable() {
		given(snapshotReader.read(ACCOMMODATION_UID))
			.willReturn(new AccommodationSearchSnapshot(3, Optional.empty()));
		given(documentWriter.delete(ACCOMMODATION_UID, 3)).willReturn(true);

		service.refreshAccommodationIndex(ACCOMMODATION_UID);

		then(documentWriter).should().delete(ACCOMMODATION_UID, 3);
		then(documentWriter).should(never()).save(any(), anyLong());
	}

	@Test
	@DisplayName("MySQL 스냅샷 트랜잭션은 ES 네트워크 I/O 전에 종료된다")
	void performsElasticsearchIoWithoutAnActiveDatabaseTransaction() throws Exception {
		given(snapshotReader.read(ACCOMMODATION_UID))
			.willReturn(new AccommodationSearchSnapshot(1, Optional.of(DOCUMENT)));
		given(documentWriter.save(DOCUMENT, 1)).willAnswer(invocation -> {
			assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
			return true;
		});

		service.refreshAccommodationIndex(ACCOMMODATION_UID);

		assertThat(AccommodationIndexingService.class
			.getMethod("refreshAccommodationIndex", UUID.class)
			.getAnnotation(Transactional.class)).isNull();
		Transactional snapshotTransaction = AccommodationSearchSnapshotReader.class
			.getMethod("read", UUID.class)
			.getAnnotation(Transactional.class);
		assertThat(snapshotTransaction).isNotNull();
		assertThat(snapshotTransaction.readOnly()).isTrue();
	}
}
