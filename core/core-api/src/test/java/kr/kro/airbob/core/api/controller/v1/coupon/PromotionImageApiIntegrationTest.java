package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.times;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import kr.kro.airbob.testsupport.ImageStorageContainer;
import tools.jackson.databind.JsonNode;

/** 이벤트 이미지의 업로드 주소 발급, 직접 업로드, 확정과 켜기 시나리오 */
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
	@DisplayName("PNG를 확정한 뒤 JPEG를 확정하면 둘 다 200과 서로 다른 주소를 받고, 상세에는 나중 이미지가 보이며 앞 이미지와 임시 파일은 남지 않는다")
	void replacesImage() {
		long id = createPromotion(promotion());

		Response first = confirmImage(id, uploadFile(id, "image/png", PNG));
		byte[] firstFile = download(imageUrl(first));
		Response second = confirmImage(id, uploadFile(id, "image/jpeg", JPEG));

		assertThat(List.of(first, second)).allSatisfy(response -> {
			assertThat(response.status()).isEqualTo(200);
			assertThat(response.data().propertyNames()).containsExactly("image_url");
		});
		assertThat(firstFile).isEqualTo(PNG);
		assertThat(imageUrl(second)).isNotEqualTo(imageUrl(first)).isEqualTo(imageUrl(getPromotion(id)));
		assertThat(download(imageUrl(second))).isEqualTo(JPEG);
		assertThat(ImageStorageContainer.shared().keys("")).singleElement()
			.satisfies(key -> assertThat(imageUrl(second)).endsWith("/" + key));
	}

	@Test
	@DisplayName("image/png로 발급받은 주소에 텍스트를 올려 확정하면 400(I003)이고 이벤트의 이미지와 그 파일은 그대로다")
	void rejectsFileThatIsNotImage() {
		long id = createPromotion(promotion());
		String current = imageUrl(uploadPromotionImage(id));
		List<String> before = storedFiles(id);

		Response response = confirmImage(id, uploadFile(id, "image/png", "텍스트".getBytes(StandardCharsets.UTF_8)));

		assertThat(response.outcome()).isEqualTo("400/I003");
		assertThat(imageUrl(getPromotion(id))).isEqualTo(current);
		assertThat(storedFiles(id)).hasSize(1).isEqualTo(before);
	}

	@Test
	@DisplayName("주소만 받고 올리지 않은 채 확정하면 409(I011)이고 이벤트의 이미지는 그대로 없다")
	void rejectsConfirmationWithoutUpload() {
		long id = createPromotion(promotion());
		String uploadId = issueImageUpload(id, "image/png", PNG.length).data().get("upload_id").asString();

		assertThat(confirmImage(id, uploadId).outcome()).isEqualTo("409/I011");

		assertThat(getPromotion(id).data().get("image_url").isNull()).isTrue();
	}

	@Test
	@DisplayName("다른 이벤트에서 발급한 업로드를 확정하면 409(I011)이고, 발급받은 이벤트에는 확정할 수 있다")
	void rejectsUploadOfAnotherPromotion() {
		long id = createPromotion(promotion());
		long other = createPromotion(promotion());
		String uploadId = uploadFile(id, "image/png", PNG);

		assertThat(confirmImage(other, uploadId).outcome()).isEqualTo("409/I011");

		assertThat(getPromotion(other).data().get("image_url").isNull()).isTrue();
		assertThat(confirmImage(id, uploadId).status()).isEqualTo(200);
	}

	@Test
	@DisplayName("이미 확정한 업로드를 다시 확정하면 409(I011)이고 이벤트의 이미지는 그대로다")
	void rejectsConfirmedUpload() {
		long id = createPromotion(promotion());
		String uploadId = uploadFile(id, "image/png", PNG);
		String current = imageUrl(confirmImage(id, uploadId));

		assertThat(confirmImage(id, uploadId).outcome()).isEqualTo("409/I011");

		assertThat(imageUrl(getPromotion(id))).isEqualTo(current);
		assertThat(storedFiles(id)).hasSize(1);
	}

	@Test
	@DisplayName("확정한 뒤 만료 전 주소에 다시 올려도 이미지는 그대로고, 같은 업로드를 다시 확정하면 200과 새 주소를 받아 새로 올린 파일만 남는다")
	void confirmsReuploadedFileAsNewImage() {
		long id = createPromotion(promotion());
		JsonNode issued = issueImageUpload(id, "image/png", PNG.length).data();
		String uploadUrl = issued.get("upload_url").asString();
		String uploadId = issued.get("upload_id").asString();
		byte[] reuploaded = PNG.clone();
		reuploaded[reuploaded.length - 1]++;

		assertThat(put(uploadUrl, "image/png", PNG)).isEqualTo(200);
		String first = imageUrl(confirmImage(id, uploadId));
		assertThat(put(uploadUrl, "image/png", reuploaded)).isEqualTo(200);
		assertThat(download(first)).isEqualTo(PNG);
		Response second = confirmImage(id, uploadId);

		assertThat(second.status()).isEqualTo(200);
		assertThat(imageUrl(second)).isNotEqualTo(first).isEqualTo(imageUrl(getPromotion(id)));
		assertThat(download(imageUrl(second))).isEqualTo(reuploaded);
		assertThat(storedFiles(id)).hasSize(1);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {"{}|400/C001", "{\"upload_id\":null}|400/C001",
		"{\"upload_id\":\"\"}|400/C004",
		"{\"upload_id\":\"promotion.png\"}|400/C004"})
	@DisplayName("upload_id가 없으면 400(C001), UUID가 아니면 400(C004)이고 error.data에 그 필드가 담긴다")
	void rejectsInvalidUploadId(String body, String outcome) {
		Response response = requestImageConfirmation(createPromotion(promotion()), body);

		assertThat(response.outcome()).isEqualTo(outcome);
		assertThat(response.errorFields()).containsExactly("upload_id");
	}

	@Test
	@DisplayName("예전처럼 파일을 담은 multipart를 확정 API에 보내면 415(C011)이고 이벤트의 이미지는 그대로 없다")
	void rejectsMultipart() {
		long id = createPromotion(promotion());

		Response response = call(ADMIN, MockMvcRequestBuilders.multipart(ADMIN_PROMOTIONS + "/{id}/image", id)
			.file(new MockMultipartFile("image", "promotion.png", MediaType.IMAGE_PNG_VALUE, PNG)));

		assertThat(response.outcome()).isEqualTo("415/C011");
		assertThat(getPromotion(id).data().get("image_url").isNull()).isTrue();
		then(storage).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("없는 이벤트에 확정하면 404(CP020)이고 저장소를 부르지 않는다")
	void rejectsConfirmationForMissingPromotion() {
		assertThat(confirmImage(MISSING_PROMOTION_ID, UUID.randomUUID().toString()).outcome()).isEqualTo("404/CP020");

		then(storage).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("이미지 변경을 DB가 커밋 직전에 거절하면 500이고, 이벤트의 이미지와 그 파일만 그대로 남으며 같은 업로드를 다시 확정할 수 있다")
	void removesCopiedFileWhenDatabaseRejectsChange() {
		long id = createPromotion(promotion());
		String current = imageUrl(uploadPromotionImage(id));
		List<String> before = storedFiles(id);
		String uploadId = uploadFile(id, "image/jpeg", JPEG);

		// 앱은 이미지 변경을 커밋 직전의 flush에서야 DB로 보냄
		jdbc.execute("CREATE TRIGGER promotion_image_reject_change BEFORE UPDATE ON promotion FOR EACH ROW "
			+ "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'rejected image change'");
		try {
			assertThat(confirmImage(id, uploadId).outcome()).isEqualTo("500/C003");
		} finally {
			jdbc.execute("DROP TRIGGER promotion_image_reject_change");
		}

		then(storage).should(times(2)).copyIfUnchanged(any(), any(), any(), any());
		assertThat(imageUrl(getPromotion(id))).isEqualTo(current);
		assertThat(storedFiles(id)).hasSize(1).isEqualTo(before);
		assertThat(confirmImage(id, uploadId).status()).isEqualTo(200);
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
	@DisplayName("이미지를 확정하는 동안 다른 관리자가 수정해도 새 이미지와 수정한 값이 모두 남는다")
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
	@DisplayName("올리기만 하고 확정하지 않은 채 켜면 409(CP021)이고 상세의 image_url은 null이다")
	void rejectsActivationBeforeConfirmation() {
		long id = createPromotion(promotion());
		uploadFile(id, "image/png", PNG);

		assertThat(updatePromotion(id, "{\"is_active\":true}").outcome()).isEqualTo("409/CP021");

		assertThat(getPromotion(id).data().get("image_url").isNull()).isTrue();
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

	/** 로그인하지 않은 브라우저처럼 이미지 주소에서 내려받은 내용 */
	private byte[] download(String imageUrl) {
		HttpResponse<byte[]> response = send(HttpRequest.newBuilder(URI.create(imageUrl)).build());
		assertThat(response.statusCode()).isEqualTo(200);
		return response.body();
	}

	private String imageUrl(Response response) {
		return response.data().get("image_url").asString();
	}
}
