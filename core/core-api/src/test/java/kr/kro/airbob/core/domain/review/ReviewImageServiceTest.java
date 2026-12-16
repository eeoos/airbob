package kr.kro.airbob.core.domain.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import kr.kro.airbob.core.domain.image.S3ImageUploader;
import kr.kro.airbob.core.domain.review.repository.ReviewImageRepository;
import kr.kro.airbob.core.domain.review.repository.ReviewRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

/** MySQL로 만들기 어려운 실패와 호출 순서만 확인, 나머지는 ReviewImageServiceIntegrationTest */
@ExtendWith(MockitoExtension.class)
@DisplayName("리뷰 이미지 서비스 단위 테스트")
class ReviewImageServiceTest {

	private static final byte[] PNG = {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

	@Mock
	private ReviewRepository reviewRepository;
	@Mock
	private ReviewImageRepository reviewImageRepository;
	@Mock
	private S3ImageUploader s3ImageUploader;
	@Mock
	private ApplicationEventPublisher applicationEventPublisher;
	@Mock
	private PlatformTransactionManager transactionManager;

	private ReviewImageService reviewImageService;

	@BeforeEach
	void setUp() {
		reviewImageService = new ReviewImageService(new ReviewReader(reviewRepository),
			new ReviewImageReader(reviewImageRepository),
			new ReviewImageWriter(reviewImageRepository, applicationEventPublisher), s3ImageUploader,
			applicationEventPublisher, transactionManager);
	}

	@Test
	@DisplayName("뒤쪽 파일 하나라도 받을 수 없으면 리뷰 조회(없는 리뷰의 404 포함)와 앞쪽 파일 업로드 없이 거부한다")
	void validatesEveryFileBeforeLookupAndUpload() {
		MockMultipartFile invalid = new MockMultipartFile("images", "invalid.png", "image/png", new byte[] {1});

		assertThatThrownBy(() -> reviewImageService.uploadReviewImages(10L, List.of(png(), invalid), 2L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_IMAGE_FORMAT));

		then(transactionManager).shouldHaveNoInteractions();
		then(reviewRepository).shouldHaveNoInteractions();
		then(s3ImageUploader).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("파일을 올린 뒤 트랜잭션을 시작하지 못하면 올린 파일을 지우고 그 실패를 그대로 던진다")
	void removesUploadedFilesWhenTheTransactionCannotStart() {
		CannotCreateTransactionException failure = new CannotCreateTransactionException("no connection");
		given(transactionManager.getTransaction(any())).willReturn(mock(TransactionStatus.class)).willThrow(failure);
		given(reviewRepository.findByIdAndAuthorId(10L, 2L))
			.willReturn(Optional.of(Review.builder().id(10L).status(ReviewStatus.PUBLISHED).build()));
		given(s3ImageUploader.upload(any(), any())).willReturn("first-url", "second-url");

		assertThatThrownBy(() -> reviewImageService.uploadReviewImages(10L, List.of(png(), png()), 2L))
			.isSameAs(failure);

		then(s3ImageUploader).should().delete("first-url");
		then(s3ImageUploader).should().delete("second-url");
	}

	private MockMultipartFile png() {
		return new MockMultipartFile("images", "review.png", "image/png", PNG);
	}
}
