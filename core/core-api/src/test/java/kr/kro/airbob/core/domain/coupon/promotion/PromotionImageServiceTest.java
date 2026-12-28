package kr.kro.airbob.core.domain.coupon.promotion;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionSystemException;

import kr.kro.airbob.core.domain.coupon.repository.PromotionRepository;
import kr.kro.airbob.core.domain.image.PresignedImageUploader;
import kr.kro.airbob.core.domain.image.S3ImageUploader;

/** MySQL로 만들기 어려운 실패만 확인, 새 파일의 뒷정리는 PresignedImageUploaderTest가, 나머지는 PromotionImageApiIntegrationTest가 확인 */
@ExtendWith(MockitoExtension.class)
@DisplayName("이벤트 이미지 서비스 단위 테스트")
class PromotionImageServiceTest {

	@Mock
	private PromotionRepository promotionRepository;
	@Mock
	private PresignedImageUploader presignedImageUploader;
	@Mock
	private S3ImageUploader s3ImageUploader;

	@Test
	@DisplayName("이미지를 바꾼 뒤 커밋 결과를 알 수 없으면 이벤트가 앞 이미지를 쓰고 있을 수 있어 앞 파일을 남긴다")
	void keepsPreviousFileWhenTheCommitOutcomeIsUnknown() {
		Promotion promotion = Promotion.builder().id(1L).imageUrl("old-url").build();
		given(promotionRepository.findById(1L)).willReturn(Optional.of(promotion));
		given(promotionRepository.findByIdForUpdate(1L)).willReturn(Optional.of(promotion));
		TransactionSystemException failure = new TransactionSystemException("connection lost");
		UUID uploadId = UUID.randomUUID();
		given(presignedImageUploader.confirm(eq("promotions/1"), eq(List.of(uploadId)), any())).willAnswer(call -> {
			call.<Function<List<String>, ?>>getArgument(2).apply(List.of("new-url"));
			throw failure;
		});
		PromotionImageService service = new PromotionImageService(new PromotionReader(promotionRepository),
			presignedImageUploader, s3ImageUploader);

		assertThatThrownBy(() -> service.confirmImage(1L, uploadId)).isSameAs(failure);

		then(s3ImageUploader).shouldHaveNoInteractions();
	}
}
