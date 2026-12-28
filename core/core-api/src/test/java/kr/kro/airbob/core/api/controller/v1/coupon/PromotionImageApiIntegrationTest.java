package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/** 이벤트 이미지 업로드와 켜기 시나리오 */
@DisplayName("이벤트 이미지와 켜기 API")
class PromotionImageApiIntegrationTest extends PromotionImageApiScenarioSupport {

	private static final long MISSING_PROMOTION_ID = 999_999L;

	@Test
	@DisplayName("두 번 올리면 둘 다 200과 서로 다른 주소를 받고, 상세에는 나중 이미지가 보이며 앞의 파일만 지운다")
	void replacesImage() {
		long id = createPromotion(promotion());

		Response first = uploadPromotionImage(id);
		Response second = uploadPromotionImage(id);

		assertThat(List.of(first, second)).allSatisfy(response -> {
			assertThat(response.status()).isEqualTo(200);
			assertThat(response.data().propertyNames()).containsExactly("image_url");
		});
		assertThat(imageUrl(second)).isNotEqualTo(imageUrl(first)).isEqualTo(imageUrl(getPromotion(id)));
		assertThat(storedFiles(id)).singleElement().satisfies(key -> assertThat(imageUrl(second)).endsWith("/" + key));
	}

	@Test
	@DisplayName("없는 이벤트에 올리면 404(CP020)이고 파일을 저장하지 않는다")
	void rejectsMissingPromotion() {
		assertThat(uploadPromotionImage(MISSING_PROMOTION_ID).outcome()).isEqualTo("404/CP020");

		then(storage).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("옛 파일을 지우지 못해도 200이고 새 이미지가 보인다")
	void keepsNewImageWhenOldFileRemovalFails() {
		long id = createPromotion(promotion());
		uploadPromotionImage(id);
		String oldKey = storedFiles(id).getFirst();
		willThrow(new IllegalStateException("S3 unavailable")).given(storage).delete(oldKey);

		Response response = uploadPromotionImage(id);

		assertThat(response.status()).isEqualTo(200);
		assertThat(imageUrl(getPromotion(id))).isEqualTo(imageUrl(response));
		assertThat(storedFiles(id)).hasSize(2).contains(oldKey);
	}

	@Test
	@DisplayName("이미지를 올리는 동안 다른 관리자가 수정해도 새 이미지와 수정한 값이 모두 남는다")
	void keepsConcurrentUpdateAndImage() {
		long id = createPromotion(promotion());

		List<Response> responses = callWhilePromotionLocked(id, () -> uploadPromotionImage(id),
			() -> updatePromotion(id, "{\"name\":\"새 이름\"}"));

		assertThat(responses).extracting(Response::status).containsExactly(200, 200);
		JsonNode detail = getPromotion(id).data();
		assertThat(detail.get("image_url").asString()).isEqualTo(imageUrl(responses.getFirst()));
		assertThat(detail.get("name").asString()).isEqualTo("새 이름");
	}

	@Test
	@DisplayName("이미지 없이 켜면 409(CP021)이고 함께 보낸 이름도 바뀌지 않으며, 이미지를 올리면 켤 수 있고 회원 목록에 나온다")
	void requiresImageToActivate() {
		long id = createPromotion(promotion());
		JsonNode before = getPromotion(id).data();

		Response rejected = updatePromotion(id, "{\"is_active\":true,\"name\":\"새 이름\"}");

		assertThat(rejected.outcome()).isEqualTo("409/CP021");
		assertThat(getPromotion(id).data()).isEqualTo(before);

		uploadPromotionImage(id);
		Response activated = updatePromotion(id, "{\"is_active\":true}");

		assertThat(activated.status()).isEqualTo(200);
		assertThat(activated.data().get("is_active").asBoolean()).isTrue();
		assertThat(getPromotion(id).data().get("is_active").asBoolean()).isTrue();
		assertThat(ids(viewPromotions(MEMBER), "id")).containsExactly(id);
	}

	private String imageUrl(Response response) {
		return response.data().get("image_url").asString();
	}
}
