package kr.kro.airbob.core.domain.coupon.promotion;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;

import kr.kro.airbob.core.domain.coupon.repository.PromotionRepository;
import kr.kro.airbob.core.domain.image.PresignedImageUploader;
import kr.kro.airbob.core.domain.image.S3ImageUploader;

/** MySQL로 만들기 어려운 실패만 확인, 나머지는 PromotionImageApiIntegrationTest */
@ExtendWith(MockitoExtension.class)
@DisplayName("이벤트 이미지 서비스 단위 테스트")
class PromotionImageServiceTest {

	private static final MockMultipartFile PNG = new MockMultipartFile("image", "promotion.png", "image/png",
		new byte[] {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});

	@Mock
	private PromotionRepository promotionRepository;
	@Mock
	private S3ImageUploader s3ImageUploader;
	@Mock
	private PresignedImageUploader presignedImageUploader;
	@Mock
	private PlatformTransactionManager transactionManager;

	private PromotionImageService promotionImageService;

	@BeforeEach
	void setUp() {
		promotionImageService = new PromotionImageService(new PromotionReader(promotionRepository), s3ImageUploader,
			presignedImageUploader, transactionManager);
		given(promotionRepository.findById(1L)).willReturn(Optional.of(promotion()));
		given(s3ImageUploader.upload(PNG, "promotions/1")).willReturn("new-url");
	}

	@Test
	@DisplayName("파일을 올린 뒤 트랜잭션을 시작하지 못하면 올린 파일만 지우고 그 실패를 그대로 던진다")
	void removesUploadedFileWhenTheTransactionCannotStart() {
		CannotCreateTransactionException failure = new CannotCreateTransactionException("no connection");
		given(transactionManager.getTransaction(any())).willThrow(failure);

		assertThatThrownBy(() -> promotionImageService.uploadImage(1L, PNG)).isSameAs(failure);

		then(s3ImageUploader).should().delete("new-url");
		then(s3ImageUploader).should(never()).delete("old-url");
	}

	@Test
	@DisplayName("커밋 결과를 알 수 없으면 이벤트가 어느 이미지를 쓰는지 몰라 새 파일과 앞 파일을 모두 남긴다")
	void keepsBothFilesWhenTheCommitOutcomeIsUnknown() {
		TransactionSystemException failure = new TransactionSystemException("connection lost");
		given(transactionManager.getTransaction(any())).willReturn(mock(TransactionStatus.class));
		given(promotionRepository.findByIdForUpdate(1L)).willReturn(Optional.of(promotion()));
		willThrow(failure).given(transactionManager).commit(any());

		assertThatThrownBy(() -> promotionImageService.uploadImage(1L, PNG)).isSameAs(failure);

		then(s3ImageUploader).should(never()).delete(any());
	}

	private Promotion promotion() {
		return Promotion.builder().id(1L).imageUrl("old-url").build();
	}
}
