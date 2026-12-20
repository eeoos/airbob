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
	@DisplayName("게시 상태와 관계없이 지금 상태로 만든 문서를 반환한다(게시 중단·삭제면 숨김 문서)")
	void returnsTheCurrentDocumentWhateverItsStatus() {
		AccommodationDocument published = AccommodationDocument.builder()
			.id(ACCOMMODATION_UID.toString())
			.status("PUBLISHED")
			.build();
		AccommodationDocument hidden = AccommodationDocument.builder()
			.id(ACCOMMODATION_UID.toString())
			.status("UNPUBLISHED")
			.build();
		given(documentBuilder.buildAccommodationDocument(ACCOMMODATION_UID))
			.willReturn(published, hidden);

		assertThat(reader.read(ACCOMMODATION_UID).document()).contains(published);
		assertThat(reader.read(ACCOMMODATION_UID).document()).contains(hidden);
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
	@DisplayName("숙소 행이 없는 UID만 문서 없는 스냅샷이다")
	void returnsNoDocumentOnlyForMissingAccommodation() {
		given(documentBuilder.buildAccommodationDocument(ACCOMMODATION_UID))
			.willThrow(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND));

		assertThat(reader.read(ACCOMMODATION_UID).document()).isEmpty();
	}

	@Test
	@DisplayName("숙소 없음이 아닌 오류는 문서 없는 스냅샷으로 바꾸지 않고 그대로 던진다")
	void rethrowsOtherFailuresInsteadOfAnEmptySnapshot() {
		CoreException failure = new CoreException(ErrorType.INTERNAL_SERVER_ERROR);
		given(documentBuilder.buildAccommodationDocument(ACCOMMODATION_UID)).willThrow(failure);

		assertThatThrownBy(() -> reader.read(ACCOMMODATION_UID).document()).isSameAs(failure);
	}
}
