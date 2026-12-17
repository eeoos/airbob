package kr.kro.airbob.core.domain.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.core.domain.search.repository.AccommodationSearchVersionRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("숙소 검색 스냅샷 리더")
class AccommodationSearchSnapshotReaderTest {

	private static final UUID ACCOMMODATION_UID = UUID.fromString("109cc081-b87d-4502-9a5e-7d7b65993056");

	@Mock
	private AccommodationDocumentBuilder documentBuilder;
	@Mock
	private AccommodationSearchVersionRepository versionRepository;
	@InjectMocks
	private AccommodationSearchSnapshotReader reader;

	@Test
	@DisplayName("현재 DB 상태가 공개일 때만 전체 문서를 반환한다")
	void returnsOnlyPublishedProjection() {
		AccommodationDocument published = AccommodationDocument.builder()
			.id(ACCOMMODATION_UID.toString())
			.status("PUBLISHED")
			.build();
		given(documentBuilder.buildAccommodationDocument(ACCOMMODATION_UID))
			.willReturn(published);

		assertThat(reader.read(ACCOMMODATION_UID).document()).contains(published);
	}

	@Test
	@DisplayName("스냅샷의 검색 번호는 번호 표의 값이고, 번호가 없는 숙소는 0이다")
	void readsSearchVersionWithTheDocument() {
		AccommodationSearchVersion version = mock(AccommodationSearchVersion.class);
		given(version.getVersion()).willReturn(5L);
		given(versionRepository.findById(ACCOMMODATION_UID)).willReturn(Optional.of(version), Optional.empty());
		given(documentBuilder.buildAccommodationDocument(ACCOMMODATION_UID))
			.willThrow(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND));

		assertThat(reader.read(ACCOMMODATION_UID).version()).isEqualTo(5);
		assertThat(reader.read(ACCOMMODATION_UID).version()).isZero();
	}

	@Test
	@DisplayName("게시 중단과 삭제/누락은 동일하게 빈 스냅샷으로 수렴한다")
	void convergesUnpublishedAndMissingToEmptySnapshot() {
		AccommodationDocument unpublished = AccommodationDocument.builder()
			.id(ACCOMMODATION_UID.toString())
			.status("UNPUBLISHED")
			.build();
		given(documentBuilder.buildAccommodationDocument(ACCOMMODATION_UID))
			.willReturn(unpublished)
			.willThrow(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND));

		assertThat(reader.read(ACCOMMODATION_UID).document()).isEmpty();
		assertThat(reader.read(ACCOMMODATION_UID).document()).isEmpty();
	}

	@Test
	@DisplayName("숙소 없음이 아닌 오류는 빈 스냅샷으로 바꾸지 않고 그대로 던진다(ES 문서를 지우지 않음)")
	void rethrowsOtherFailuresInsteadOfAnEmptySnapshot() {
		CoreException failure = new CoreException(ErrorType.INTERNAL_SERVER_ERROR);
		given(documentBuilder.buildAccommodationDocument(ACCOMMODATION_UID)).willThrow(failure);

		assertThatThrownBy(() -> reader.read(ACCOMMODATION_UID).document()).isSameAs(failure);
	}
}
