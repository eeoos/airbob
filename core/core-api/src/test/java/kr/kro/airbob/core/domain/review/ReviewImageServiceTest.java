package kr.kro.airbob.core.domain.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockMultipartFile;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.image.S3ImageUploader;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberStatus;
import kr.kro.airbob.core.domain.review.repository.ReviewImageRepository;
import kr.kro.airbob.core.domain.review.repository.ReviewRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("리뷰 이미지 서비스 단위 테스트")
class ReviewImageServiceTest {

	@Mock
	private ReviewRepository reviewRepository;
	@Mock
	private ReviewImageRepository reviewImageRepository;
	@Mock
	private S3ImageUploader s3ImageUploader;

	private ReviewImageService reviewImageService;

	@BeforeEach
	void setUp() {
		reviewImageService = new ReviewImageService(new ReviewReader(reviewRepository),
			new ReviewImageReader(reviewImageRepository), new ReviewImageWriter(reviewImageRepository),
			s3ImageUploader);
	}

	@Test
	@DisplayName("리뷰 이미지 업로드 결과에 저장된 이미지 ID와 URL을 반환한다")
	void returnsUploadedImageIdsAndUrls() throws IOException {
		Review review = review(10L, 4, accommodation(), member());
		MockMultipartFile image = new MockMultipartFile(
			"images", "review.jpg", "image/jpeg", new byte[] {1});
		ReviewImage savedImage = ReviewImage.builder()
			.id(20L)
			.review(review)
			.imageUrl("https://cdn.example.com/review.jpg")
			.build();
		given(reviewRepository.findByIdAndAuthorId(10L, 2L)).willReturn(Optional.of(review));
		given(s3ImageUploader.upload(image, "reviews/10"))
			.willReturn(savedImage.getImageUrl());
		given(reviewImageRepository.saveAll(anyList())).willReturn(List.of(savedImage));

		List<StoredImage> response = reviewImageService.uploadReviewImages(10L, List.of(image), 2L);

		assertThat(response).containsExactly(
			new StoredImage(20L, "https://cdn.example.com/review.jpg"));
	}

	@Test
	@DisplayName("이미지를 읽지 못하면 원인을 이은 IMAGE_UPLOAD_FAILED를 던지고 서비스는 로그를 남기지 않는다")
	void throwsUploadFailureWithItsCauseWithoutLogging() throws IOException {
		Review review = review(10L, 4, accommodation(), member());
		MockMultipartFile image = new MockMultipartFile(
			"images", "review.jpg", "image/jpeg", new byte[] {1});
		IOException readFailure = new IOException("unreadable upload");
		given(reviewRepository.findByIdAndAuthorId(10L, 2L)).willReturn(Optional.of(review));
		given(s3ImageUploader.upload(image, "reviews/10")).willThrow(readFailure);
		Logger serviceLogger = (Logger)LoggerFactory.getLogger(ReviewImageService.class);
		ListAppender<ILoggingEvent> logs = new ListAppender<>();
		logs.start();
		serviceLogger.addAppender(logs);

		try {
			assertThatThrownBy(() -> reviewImageService.uploadReviewImages(10L, List.of(image), 2L))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.IMAGE_UPLOAD_FAILED))
				.hasCause(readFailure);
			assertThat(logs.list).isEmpty();
		} finally {
			serviceLogger.detachAppender(logs);
		}
		then(reviewImageRepository).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("본인 리뷰의 이미지 파일과 연결을 삭제한다")
	void deletesOwnedImage() {
		Review review = review(10L, 4, accommodation(), member());
		ReviewImage image = ReviewImage.builder()
			.id(20L)
			.review(review)
			.imageUrl("https://cdn.example.com/review.jpg")
			.build();
		given(reviewRepository.findByIdAndAuthorId(10L, 2L)).willReturn(Optional.of(review));
		given(reviewImageRepository.findByIdAndReviewAuthorId(20L, 2L))
			.willReturn(Optional.of(image));

		reviewImageService.deleteReviewImage(10L, 20L, 2L);

		then(s3ImageUploader).should().delete(image.getImageUrl());
		then(reviewImageRepository).should().delete(image);
	}

	@Test
	@DisplayName("뒤쪽 파일이 유효하지 않으면 리뷰 조회와 앞쪽 파일 업로드 없이 거부한다")
	void validatesEveryFileBeforeUploadingAnyFile() {
		var valid = new MockMultipartFile("images", "review.png", "image/png", new byte[] {1});
		var invalid = new MockMultipartFile("images", "invalid.txt", "text/plain", new byte[] {1});
		assertThatThrownBy(() -> reviewImageService.uploadReviewImages(10L, List.of(valid, invalid), 2L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_IMAGE_FORMAT));
		then(reviewRepository).shouldHaveNoInteractions();
		then(s3ImageUploader).shouldHaveNoInteractions();
		then(reviewImageRepository).shouldHaveNoInteractions();
	}

	static Stream<Arguments> invalidImageFiles() {
		return Stream.of(
			Arguments.of(new MockMultipartFile("images", "empty.png", "image/png", new byte[0]),
				ErrorType.EMPTY_IMAGE_FILE),
			Arguments.of(new MockMultipartFile("images", "large.png", "image/png",
				new byte[ReviewImageService.MAX_IMAGE_SIZE + 1]), ErrorType.UPLOAD_SIZE_EXCEEDED),
			Arguments.of(new MockMultipartFile("images", "image.jpg", "image/gif", new byte[] {1}),
				ErrorType.INVALID_IMAGE_FORMAT));
	}

	@ParameterizedTest(name = "{1}")
	@MethodSource("invalidImageFiles")
	@DisplayName("빈 파일은 400(I007), 10MiB 초과는 413(I009), jpeg·png가 아닌 파일은 400(I003)으로 리뷰 조회(없는 리뷰의 404 포함)와 저장소 업로드 전에 거부한다")
	void rejectsInvalidImageFileBeforeLookupAndUpload(MockMultipartFile file, ErrorType errorType) {
		assertThatThrownBy(() -> reviewImageService.uploadReviewImages(10L, List.of(file), 2L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(errorType));

		then(reviewRepository).shouldHaveNoInteractions();
		then(s3ImageUploader).shouldHaveNoInteractions();
		then(reviewImageRepository).shouldHaveNoInteractions();
	}

	private Accommodation accommodation() {
		return Accommodation.builder()
			.id(1L)
			.accommodationUid(UUID.fromString("11111111-1111-1111-1111-111111111111"))
			.status(AccommodationStatus.PUBLISHED)
			.build();
	}

	private Member member() {
		return Member.builder()
			.id(2L)
			.status(MemberStatus.ACTIVE)
			.build();
	}

	private Review review(Long id, int rating, Accommodation accommodation, Member author) {
		return Review.builder()
			.id(id)
			.rating(rating)
			.content("기존 내용")
			.status(ReviewStatus.PUBLISHED)
			.accommodation(accommodation)
			.author(author)
			.build();
	}
}
