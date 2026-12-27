package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.times;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import io.awspring.cloud.s3.S3Template;
import tools.jackson.databind.JsonNode;

/**
 * 관리자의 이벤트 삭제 시나리오, 저장소는 목이고 올린 파일과 지운 파일로 남은 파일을 확인
 * 권한은 PromotionManagementApiIntegrationTest가, 커밋하지 못한 삭제는 PromotionServiceTest가 확인
 */
@DisplayName("이벤트 삭제 API")
class PromotionDeletionApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	@Autowired
	private S3Template s3Template;

	@Test
	@DisplayName("꺼져 있고 회차가 없는 이벤트를 지우면 200이고, 상세는 404(CP020)이며 목록에는 회차가 있는 다른 이벤트만 나온다")
	void deletesInactivePromotionWithoutCoupons() {
		long id = createPromotion(promotion());
		long other = createPromotion(promotion());
		createCoupon(other, couponOn("2027-01-05"));

		Response response = deletePromotion(id);

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.data().isNull()).isTrue();
		assertThat(getPromotion(id).outcome()).isEqualTo("404/CP020");
		assertThat(ids(call(ADMIN, MockMvcRequestBuilders.get(ADMIN_PROMOTIONS)), "id")).containsExactly(other);
	}

	@Test
	@DisplayName("켜진 이벤트를 지우면 회차가 있든 없든 409(CP023)이고 이벤트와 회차는 그대로다")
	void rejectsActivePromotion() {
		long withoutCoupons = createActivePromotion(promotion());
		long withCoupon = createActivePromotion(promotion());
		long couponId = createCoupon(withCoupon, couponOn("2027-01-05"));
		List<JsonNode> before = List.of(getPromotion(withoutCoupons).data(), getPromotion(withCoupon).data());

		assertThat(deletePromotion(withoutCoupons).outcome()).isEqualTo("409/CP023");
		assertThat(deletePromotion(withCoupon).outcome()).isEqualTo("409/CP023");

		assertThat(List.of(getPromotion(withoutCoupons).data(), getPromotion(withCoupon).data())).isEqualTo(before);
		assertThat(managedCoupon(couponId).isMissingNode()).isFalse();
	}

	@Test
	@DisplayName("꺼진 이벤트에 비활성 회차가 남아 있으면 409(CP024)이고, 그 회차를 지우면 이벤트도 지울 수 있다")
	void deletesPromotionAfterItsCoupon() {
		long id = createPromotion(promotion());
		long couponId = createCoupon(id, couponOn("2027-01-05").put("is_active", false));

		assertThat(deletePromotion(id).outcome()).isEqualTo("409/CP024");
		assertThat(getPromotion(id).status()).isEqualTo(200);

		assertThat(delete(couponId).status()).isEqualTo(200);
		assertThat(deletePromotion(id).status()).isEqualTo(200);
	}

	@Test
	@DisplayName("쿠폰이 나간 이벤트는 끈 뒤에도, 발급이 끝난 뒤에도 회차가 남아 409(CP024)이고 회원의 쿠폰은 그대로다")
	void rejectsPromotionWithIssuedCoupon() {
		long couponId = createOpen(campaign());
		long id = promotionOf(couponId);
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		turnOffPromotionOf(couponId);

		assertThat(delete(couponId).outcome()).isEqualTo("409/CP014");
		assertThat(deletePromotion(id).outcome()).isEqualTo("409/CP024");
		moveTo(ISSUE_END);
		assertThat(deletePromotion(id).outcome()).isEqualTo("409/CP024");

		assertThat(owned(MEMBER, couponId).isMissingNode()).isFalse();
	}

	@Test
	@DisplayName("이미 지운 이벤트를 다시 지우면 404(CP020)다")
	void rejectsDeletedPromotion() {
		long id = createPromotion(promotion());
		assertThat(deletePromotion(id).status()).isEqualTo(200);

		assertThat(deletePromotion(id).outcome()).isEqualTo("404/CP020");
	}

	@Test
	@DisplayName("두 관리자가 동시에 지우면 한 명은 200, 다른 한 명은 404(CP020)다")
	void deletesOnceWhenRequestedTogether() {
		long id = createPromotion(promotion());

		assertThat(callWhilePromotionLocked(id, () -> deletePromotion(id), () -> deletePromotion(id)))
			.extracting(Response::outcome)
			.containsExactlyInAnyOrder("200/", "404/CP020");
	}

	@Test
	@DisplayName("이미지가 있는 이벤트를 지우면 200이고 저장소에 그 파일이 없다")
	void deletesImageFile() {
		long id = createPromotionWithImage();
		assertThat(storedFiles()).hasSize(1);

		assertThat(deletePromotion(id).status()).isEqualTo(200);

		assertThat(storedFiles()).isEmpty();
	}

	@Test
	@DisplayName("이미지 저장소가 멈춰 파일을 지우지 못해도 200이고 이벤트는 지워진다")
	void deletesPromotionWhenImageRemovalFails() {
		long id = createPromotionWithImage();
		willThrow(new IllegalStateException("S3 unavailable")).given(s3Template).deleteObject(any(), any());

		assertThat(deletePromotion(id).status()).isEqualTo(200);

		then(s3Template).should().deleteObject(any(), any());
		assertThat(getPromotion(id).outcome()).isEqualTo("404/CP020");
	}

	@Test
	@DisplayName("거절한 삭제는 이미지 파일을 지우지 않는다")
	void keepsImageFileOfRejectedDeletion() {
		long id = createActivePromotion(promotion());

		assertThat(deletePromotion(id).outcome()).isEqualTo("409/CP023");

		assertThat(storedFiles()).hasSize(1);
	}

	@Test
	@DisplayName("회차 만들기와 겹치면 먼저 처리된 쪽만 성공해, 삭제가 먼저면 만들기가 404(CP020)이고 만들기가 먼저면 삭제가 409(CP024)다")
	void processesCouponCreationInOrder() {
		long deletedFirst = createPromotion(promotion());
		long createdFirst = createPromotion(promotion());

		assertThat(callWhilePromotionLocked(deletedFirst, () -> deletePromotion(deletedFirst),
			() -> requestCoupon(deletedFirst, couponOn("2027-01-05")))).extracting(Response::outcome)
			.containsExactly("200/", "404/CP020");
		assertThat(callWhilePromotionLocked(createdFirst, () -> requestCoupon(createdFirst, couponOn("2027-01-05")),
			() -> deletePromotion(createdFirst))).extracting(Response::outcome)
			.containsExactly("201/", "409/CP024");
	}

	@Test
	@DisplayName("켜기와 겹치면 먼저 처리된 쪽만 성공해, 삭제가 먼저면 켜기가 404(CP020)이고 켜기가 먼저면 삭제가 409(CP023)다")
	void processesActivationInOrder() {
		long deletedFirst = createPromotionWithImage();
		long activatedFirst = createPromotionWithImage();

		assertThat(callWhilePromotionLocked(deletedFirst, () -> deletePromotion(deletedFirst),
			() -> updatePromotion(deletedFirst, "{\"is_active\":true}"))).extracting(Response::outcome)
			.containsExactly("200/", "404/CP020");
		assertThat(callWhilePromotionLocked(activatedFirst,
			() -> updatePromotion(activatedFirst, "{\"is_active\":true}"),
			() -> deletePromotion(activatedFirst))).extracting(Response::outcome)
			.containsExactly("200/", "409/CP023");
	}

	@Test
	@DisplayName("삭제가 이미지 업로드보다 먼저 처리되면 업로드는 404(CP020)이고, 앞 이미지도 새 이미지도 저장소에 남지 않는다")
	void leavesNoImageFileWhenDeletedBeforeUpload() {
		long id = createPromotionWithImage();

		assertThat(callWhilePromotionLocked(id, () -> deletePromotion(id),
			() -> uploadPromotionImage(id, promotionImage()))).extracting(Response::outcome)
			.containsExactly("200/", "404/CP020");

		then(s3Template).should(times(2)).upload(any(), any(), any(), any());
		assertThat(storedFiles()).isEmpty();
	}

	@Test
	@DisplayName("이미지 업로드가 삭제보다 먼저 처리되면 둘 다 200이고, 앞 이미지도 새 이미지도 저장소에 남지 않는다")
	void leavesNoImageFileWhenUploadedBeforeDeletion() {
		long id = createPromotionWithImage();

		assertThat(callWhilePromotionLocked(id, () -> uploadPromotionImage(id, promotionImage()),
			() -> deletePromotion(id))).extracting(Response::outcome)
			.containsExactly("200/", "200/");

		then(s3Template).should(times(2)).upload(any(), any(), any(), any());
		assertThat(storedFiles()).isEmpty();
	}

	/** 이미지를 올린 꺼진 이벤트 */
	private long createPromotionWithImage() {
		long id = createPromotion(promotion());
		assertThat(uploadPromotionImage(id, promotionImage()).status()).isEqualTo(200);
		return id;
	}

	private Response deletePromotion(long promotionId) {
		return call(ADMIN, MockMvcRequestBuilders.delete(ADMIN_PROMOTIONS + "/{id}", promotionId));
	}

	/** 저장소에 남은 파일의 키, 올린 파일에서 지운 파일을 뺀 것 */
	private List<String> storedFiles() {
		ArgumentCaptor<String> uploaded = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> deleted = ArgumentCaptor.forClass(String.class);
		then(s3Template).should(atLeast(0)).upload(any(), uploaded.capture(), any(), any());
		then(s3Template).should(atLeast(0)).deleteObject(any(), deleted.capture());
		List<String> stored = new ArrayList<>(uploaded.getAllValues());
		stored.removeAll(deleted.getAllValues());
		return stored;
	}
}
