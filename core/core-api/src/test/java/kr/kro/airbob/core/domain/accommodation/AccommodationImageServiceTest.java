package kr.kro.airbob.core.domain.accommodation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationSearchRefreshRequester;
import kr.kro.airbob.core.domain.image.S3ImageUploader;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

/** MySQL로 만들기 어려운 실패와 호출 순서만 확인, 나머지는 AccommodationImageServiceIntegrationTest */
@ExtendWith(MockitoExtension.class)
@DisplayName("숙소 이미지 서비스 단위 테스트")
class AccommodationImageServiceTest {

	private static final byte[] PNG = {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

	@Mock
	private AccommodationReader accommodationReader;
	@Mock
	private AccommodationWriter accommodationWriter;
	@Mock
	private AccommodationImageReader accommodationImageReader;
	@Mock
	private AccommodationImageWriter accommodationImageWriter;
	@Mock
	private S3ImageUploader s3ImageUploader;
	@Mock
	private PlatformTransactionManager transactionManager;
	@Mock
	private AccommodationDetailCacheInvalidationPublisher cacheInvalidationPublisher;
	@Mock
	private AccommodationSearchRefreshRequester searchRefreshRequester;

	private AccommodationImageService accommodationImageService;

	@BeforeEach
	void setUp() {
		accommodationImageService = new AccommodationImageService(accommodationReader, accommodationWriter,
			accommodationImageReader, accommodationImageWriter, s3ImageUploader, transactionManager,
			cacheInvalidationPublisher, searchRefreshRequester);
	}

	static Stream<Arguments> invalidImageFiles() {
		return Stream.of(
			Arguments.of(new MockMultipartFile("images", "empty.png", "image/png", new byte[0]),
				ErrorType.EMPTY_IMAGE_FILE),
			Arguments.of(new MockMultipartFile("images", "large.png", "image/png",
				new byte[10 * 1024 * 1024 + 1]), ErrorType.UPLOAD_SIZE_EXCEEDED),
			Arguments.of(new MockMultipartFile("images", "image.jpg", "image/gif", new byte[] {1}),
				ErrorType.INVALID_IMAGE_FORMAT));
	}

	@ParameterizedTest(name = "{1}")
	@MethodSource("invalidImageFiles")
	@DisplayName("빈 파일은 400(I007), 10MiB 초과는 413(I009), jpeg·png가 아닌 파일은 400(I003)으로 숙소 확인(없는 숙소의 404 포함)과 저장소 업로드 전에 거부한다")
	void rejectsInvalidImageFileBeforeLookupAndUpload(MockMultipartFile file, ErrorType errorType) {
		assertThatThrownBy(() -> accommodationImageService.uploadImages(1L, List.of(file), 2L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(errorType));

		then(transactionManager).shouldHaveNoInteractions();
		then(accommodationReader).shouldHaveNoInteractions();
		then(s3ImageUploader).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("뒤쪽 파일이 유효하지 않으면 숙소 확인과 앞쪽 파일 업로드 없이 거부한다")
	void validatesEveryFileBeforeUploadingAnyFile() {
		var invalid = new MockMultipartFile("images", "invalid.txt", "text/plain", new byte[] {1});

		assertThatThrownBy(() -> accommodationImageService.uploadImages(1L, List.of(png(), invalid), 2L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_IMAGE_FORMAT));

		then(transactionManager).shouldHaveNoInteractions();
		then(accommodationReader).shouldHaveNoInteractions();
		then(s3ImageUploader).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("파일을 올린 뒤 트랜잭션을 시작하지 못하면 올린 파일을 지우고 그 실패를 그대로 던진다")
	void removesUploadedFilesWhenTheTransactionCannotStart() {
		CannotCreateTransactionException failure = new CannotCreateTransactionException("no connection");
		given(transactionManager.getTransaction(any())).willReturn(mock(TransactionStatus.class)).willThrow(failure);
		given(accommodationReader.existsOwned(1L, 2L)).willReturn(true);
		given(s3ImageUploader.upload(any(), any())).willReturn("first-url", "second-url");

		assertThatThrownBy(() -> accommodationImageService.uploadImages(1L, List.of(png(), png()), 2L))
			.isSameAs(failure);

		then(s3ImageUploader).should().delete("first-url");
		then(s3ImageUploader).should().delete("second-url");
	}

	private static MockMultipartFile png() {
		return new MockMultipartFile("images", "room.png", "image/png", PNG);
	}
}
