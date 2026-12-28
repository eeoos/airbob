package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import kr.kro.airbob.testsupport.ImageStorageContainer;
import tools.jackson.databind.JsonNode;

/** 이벤트 이미지의 업로드 주소 발급과 업로드, 켜기 시나리오 */
@DisplayName("이벤트 이미지와 켜기 API")
class PromotionImageApiIntegrationTest extends PromotionImageApiScenarioSupport {

	private static final long MISSING_PROMOTION_ID = 999_999L;

	@Test
	@DisplayName("업로드 주소를 받으면 200과 upload_id, upload_url, 10분 뒤의 UTC 만료 시각을 받고, 알린 파일만 올릴 수 있으며 이벤트의 이미지는 그대로 없다")
	void issuesUploadUrl() {
		long id = createPromotion(promotion());

		Response response = issueImageUpload(id, "image/png", PNG.length);

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.data().propertyNames()).containsExactly("upload_id", "upload_url", "expires_at");
		String uploadId = response.data().get("upload_id").asString();
		assertThat(uploadId).isEqualTo(UUID.fromString(uploadId).toString());
		assertThat(response.data().get("expires_at").asString()).endsWith("Z");
		assertThat(Instant.parse(response.data().get("expires_at").asString()))
			.isCloseTo(Instant.now().plus(10, ChronoUnit.MINUTES), within(30, ChronoUnit.SECONDS));
		String uploadUrl = response.data().get("upload_url").asString();
		assertThat(put(uploadUrl, "image/jpeg", PNG)).isEqualTo(403);
		assertThat(put(uploadUrl, "image/png", PNG)).isEqualTo(200);
		assertThat(ImageStorageContainer.shared().keys(""))
			.containsExactly("uploads/promotions/" + id + "/" + uploadId);
		assertThat(getPromotion(id).data().get("image_url").isNull()).isTrue();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"{\"content_type\":\"image/png\"}                | content_type이 있고 size가 없음 | size",
		"{\"content_type\":\"image/png\",\"size\":null}  | size가 null                   | size",
		"{\"size\":9}                                    | content_type이 없음           | content_type"
	})
	@DisplayName("파일 정보를 빠뜨리면 400(C001)이고 error.data에 그 필드가 담긴다")
	void rejectsMissingFileInfo(String body, String label, String field) {
		Response response = issueImageUpload(createPromotion(promotion()), body);

		assertThat(response.outcome()).isEqualTo("400/C001");
		assertThat(response.errorFields()).containsExactly(field);
	}

	@ParameterizedTest(name = "{0} {1}바이트이면 {2}")
	@CsvSource({"image/jpeg, 0, 400/I007", "image/jpeg, 1, 200/", "image/jpeg, 10485760, 200/",
		"image/jpeg, 10485761, 413/I009", "image/gif, 9, 400/I003"})
	@DisplayName("업로드 주소는 1바이트부터 10MiB까지의 JPEG와 PNG에만 발급한다")
	void issuesOnlyForAcceptableFile(String contentType, long size, String outcome) {
		assertThat(issueImageUpload(createPromotion(promotion()), contentType, size).outcome()).isEqualTo(outcome);
	}

	@Test
	@DisplayName("없는 이벤트의 업로드 주소는 404(CP020)이고, 받을 수 없는 파일이면 이벤트보다 파일을 먼저 거절한다")
	void rejectsIssueForMissingPromotion() {
		assertThat(issueImageUpload(MISSING_PROMOTION_ID, "image/png", PNG.length).outcome()).isEqualTo("404/CP020");
		assertThat(issueImageUpload(MISSING_PROMOTION_ID, "image/gif", PNG.length).outcome()).isEqualTo("400/I003");

		then(storage).shouldHaveNoInteractions();
	}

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
