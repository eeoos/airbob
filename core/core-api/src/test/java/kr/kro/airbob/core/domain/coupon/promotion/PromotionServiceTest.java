package kr.kro.airbob.core.domain.coupon.promotion;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;

import kr.kro.airbob.core.domain.coupon.CouponCampaignChanger;
import kr.kro.airbob.core.domain.coupon.CouponCampaignSynchronizer;
import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.image.S3ImageUploader;

/** MySQL로 만들기 어려운 실패만 확인, 나머지는 PromotionManagementApiIntegrationTest와 PromotionDeletionApiIntegrationTest */
@ExtendWith(MockitoExtension.class)
@DisplayName("이벤트 서비스 단위 테스트")
class PromotionServiceTest {

	@Mock
	private PromotionReader promotionReader;
	@Mock
	private PromotionWriter promotionWriter;
	@Mock
	private CouponReader couponReader;
	@Mock
	private CouponCampaignChanger campaignChanger;
	@Mock
	private CouponCampaignSynchronizer campaignSynchronizer;
	@Mock
	private S3ImageUploader s3ImageUploader;
	@Mock
	private PlatformTransactionManager transactionManager;
	@InjectMocks
	private PromotionService promotionService;

	@Test
	@DisplayName("삭제를 커밋하지 못하면 이벤트가 이미지를 계속 쓸 수 있어 파일을 남기고 그 실패를 그대로 던진다")
	void keepsImageFileWhenTheDeletionIsNotCommitted() {
		TransactionSystemException failure = new TransactionSystemException("connection lost");
		given(transactionManager.getTransaction(any())).willReturn(mock(TransactionStatus.class));
		given(promotionReader.readForUpdate(1L)).willReturn(Promotion.builder().id(1L).imageUrl("image-url").build());
		willThrow(failure).given(transactionManager).commit(any());

		assertThatThrownBy(() -> promotionService.deletePromotion(1L)).isSameAs(failure);

		then(s3ImageUploader).shouldHaveNoInteractions();
	}
}
