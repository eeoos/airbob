package kr.kro.airbob.core.api.controller.v1.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import io.awspring.cloud.s3.S3Template;
import kr.kro.airbob.client.s3.S3StorageClient;
import kr.kro.airbob.testsupport.ImageStorageContainer;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;

/**
 * 리뷰 이미지의 업로드 주소 발급, 직접 업로드, 확정 시나리오
 * 숙소와 같은 코드가 처리하는 요청 형식과 파일 검사는 AccommodationImageApiIntegrationTest가 확인
 */
@DisplayName("리뷰 이미지 API")
class ReviewImageApiIntegrationTest extends ImageApiScenarioSupport {

	@Autowired
	private S3Template s3Template;
	@Autowired
	private S3Client s3Client;
	@Value("${cloud.aws.s3.bucket}")
	private String bucket;

	private long author;
	private long accommodation;
	private long review;

	@Override
	String imagesPath(long reviewId) {
		return reviewPath(reviewId) + "/images";
	}

	@BeforeEach
	void setUp() {
		author = insertMember();
		accommodation = insertAccommodation(insertMember(), "PUBLISHED");
		review = insertReview(author);
	}

	@Test
	@DisplayName("발급은 200과 파일 순서의 업로드 주소를, 확정은 201과 보낸 순서의 사진을 주고, 확정한 사진만 리뷰 목록에 나오며 임시 파일은 남지 않는다")
	void attachesConfirmedImages() {
		List<String> uploadIds = upload(author, review, new Upload(PNG_TYPE, PNG), new Upload(JPEG_TYPE, JPEG));
		assertThat(shownImageUrls()).isEmpty();

		Response response = confirm(author, review, uploadIds.reversed());

		assertThat(response.status()).isEqualTo(201);
		assertThat(response.data().propertyNames()).containsExactly("uploaded_images");
		assertThat(response.uploadedImageUrls()).extracting(url -> open(url).body()).containsExactly(JPEG, PNG);
		assertThat(shownImageUrls()).isEqualTo(response.uploadedImageUrls());
		assertThat(ImageStorageContainer.shared().keys("")).hasSize(2)
			.allMatch(key -> key.startsWith("reviews/" + review + "/"));
	}

	@Test
	@DisplayName("주소가 만료되기 전에 올린 파일은 주소가 만료된 뒤에도 확정해 201을 받고 리뷰 목록에 나온다")
	void confirmsAfterUploadUrlExpires() {
		// 10분을 기다리지 않도록 유효 시간만 줄여 실제로 서명, 느린 CI에서도 첫 업로드가 끝날 만큼 여유를 둠
		S3StorageClient shortLived = new S3StorageClient(s3Template, s3Client, bucket);
		willAnswer(call -> shortLived.signUpload(call.getArgument(0), call.getArgument(1), call.getArgument(2),
			Duration.ofSeconds(5))).given(storage).signUpload(any(), any(), anyLong(), any());
		JsonNode issued = issue(author, review, new NewFile(PNG_TYPE, PNG.length)).data().at("/uploads/0");
		String uploadUrl = issued.get("upload_url").asString();
		assertThat(put(uploadUrl, PNG_TYPE, PNG)).isEqualTo(200);
		await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(200))
			.until(() -> put(uploadUrl, PNG_TYPE, PNG) == 403);

		Response response = confirm(author, review, List.of(issued.get("upload_id").asString()));

		assertThat(response.status()).isEqualTo(201);
		assertThat(shownImageUrls()).hasSize(1).isEqualTo(response.uploadedImageUrls());
	}

	@Test
	@DisplayName("파일을 올린 뒤 리뷰를 지우면 확정은 404(V001)이고 리뷰의 사진 파일은 남지 않는다")
	void rejectsConfirmationAfterReviewDeletion() {
		List<String> uploadIds = upload(author, review, new Upload(PNG_TYPE, PNG));
		assertThat(call(author, MockMvcRequestBuilders.delete(reviewPath(review))).status()).isEqualTo(200);

		assertThat(confirm(author, review, uploadIds).outcome()).isEqualTo("404/V001");

		assertThat(ImageStorageContainer.shared().keys("reviews/")).isEmpty();
	}

	@Test
	@DisplayName("다른 회원의 리뷰와 없는 리뷰에는 발급과 확정이 모두 404(V001)이고 저장소를 부르지 않는다")
	void rejectsReviewOfAnotherMember() {
		long othersReview = insertReview(insertMember());

		for (long target : List.of(othersReview, nextId())) {
			assertThat(issue(author, target, new NewFile(PNG_TYPE, PNG.length)).outcome()).isEqualTo("404/V001");
			assertThat(confirm(author, target, List.of(UUID.randomUUID().toString())).outcome())
				.isEqualTo("404/V001");
		}

		then(storage).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("세션이 없으면 발급과 확정이 모두 401(M004)이다")
	void rejectsRequestsWithoutSession() {
		assertThat(issue(null, review, new NewFile(PNG_TYPE, PNG.length)).outcome()).isEqualTo("401/M004");
		assertThat(confirm(null, review, List.of(UUID.randomUUID().toString())).outcome()).isEqualTo("401/M004");
	}

	@Test
	@DisplayName("받을 수 없는 파일이면 없는 리뷰보다 파일을 먼저 400(I003)으로 거절한다")
	void rejectsUnsupportedFileBeforeReview() {
		assertThat(issue(author, nextId(), new NewFile("image/gif", 9)).outcome()).isEqualTo("400/I003");
	}

	@Test
	@DisplayName("사진이 9장인 리뷰에 한 장의 발급은 200, 두 장의 발급은 409(I010)이다")
	void limitsImagesWhenIssuing() {
		insertImages(9);
		NewFile file = new NewFile(PNG_TYPE, PNG.length);

		assertThat(issue(author, review, file).status()).isEqualTo(200);
		assertThat(issue(author, review, file, file).outcome()).isEqualTo("409/I010");
	}

	@Test
	@DisplayName("사진이 8장인 리뷰에 두 장씩 두 묶음을 동시에 확정하면 하나는 201, 하나는 409(I010)이고 사진은 10장이며 거절된 묶음의 복사본은 남지 않는다")
	void limitsImagesOfConcurrentConfirmations() throws Exception {
		insertImages(8);
		List<String> first = upload(author, review, new Upload(PNG_TYPE, PNG), new Upload(PNG_TYPE, PNG));
		List<String> second = upload(author, review, new Upload(JPEG_TYPE, JPEG), new Upload(JPEG_TYPE, JPEG));
		// 두 요청이 잠금 없는 첫 확인을 모두 지나 함께 파일을 옮기게 해, 행을 잠근 뒤의 재확인만 한도를 지킴
		CyclicBarrier bothCopying = new CyclicBarrier(2);
		willAnswer(call -> {
			bothCopying.await(10, TimeUnit.SECONDS);
			return call.callRealMethod();
		}).given(storage).copyIfUnchanged(any(), any(), any(), any());

		List<String> outcomes;
		try (var executor = Executors.newFixedThreadPool(2)) {
			var firstResponse = executor.submit(() -> confirm(author, review, first));
			var secondResponse = executor.submit(() -> confirm(author, review, second));
			outcomes = List.of(firstResponse.get(20, TimeUnit.SECONDS).outcome(),
				secondResponse.get(20, TimeUnit.SECONDS).outcome());
		}

		assertThat(outcomes).containsExactlyInAnyOrder("201/", "409/I010");
		assertThat(shownImageUrls()).hasSize(10);
		assertThat(ImageStorageContainer.shared().keys("reviews/" + review + "/")).hasSize(2);
	}

	@Test
	@DisplayName("자기의 다른 리뷰에서 발급한 업로드를 확정하면 409(I011)이고, 발급받은 리뷰에는 확정할 수 있다")
	void rejectsUploadOfAnotherReview() {
		List<String> uploadIds = upload(author, review, new Upload(PNG_TYPE, PNG));
		accommodation = insertAccommodation(insertMember(), "PUBLISHED");
		long other = insertReview(author);

		assertThat(confirm(author, other, uploadIds).outcome()).isEqualTo("409/I011");

		assertThat(confirm(author, review, uploadIds).status()).isEqualTo(201);
	}

	@Test
	@DisplayName("예전처럼 파일을 담은 multipart를 확정 API에 보내면 415(C011)이고 리뷰의 사진은 그대로다")
	void rejectsMultipart() {
		assertThat(sendMultipart(author, review).outcome()).isEqualTo("415/C011");

		assertThat(shownImageUrls()).isEmpty();
		then(storage).shouldHaveNoInteractions();
	}

	/** 로그인하지 않고 보는 숙소의 리뷰 목록에 나오는 모든 사진 */
	private List<String> shownImageUrls() {
		Response response = call(null,
			MockMvcRequestBuilders.get("/api/v1/accommodations/" + accommodation + "/reviews"));
		assertThat(response.status()).isEqualTo(200);
		return IntStream.range(0, response.data().get("reviews").size())
			.mapToObj(index -> Response.imageUrls(response.data().get("reviews").get(index).get("images")))
			.flatMap(List::stream)
			.toList();
	}

	/** 숙소의 게시 리뷰와 그 리뷰까지 센 평점 집계 */
	private long insertReview(long memberId) {
		long id = nextId();
		jdbc.update("""
			INSERT INTO review (id, accommodation_id, member_id, rating, content, status, created_at, updated_at)
			VALUES (?, ?, ?, 4, '좋은 숙소', 'PUBLISHED', NOW(6), NOW(6))
			""", id, accommodation, memberId);
		jdbc.update("""
			INSERT INTO accommodation_review_summary
				(accommodation_id, total_review_count, rating_sum, average_rating, updated_at)
			VALUES (?, 1, 4, 4.00, NOW(6))
			ON DUPLICATE KEY UPDATE total_review_count = total_review_count + 1, rating_sum = rating_sum + 4
			""", accommodation);
		return id;
	}

	/** 저장소에 파일이 없는 이미지 행만 추가 */
	private void insertImages(int count) {
		IntStream.range(0, count).forEach(index -> jdbc.update("""
			INSERT INTO review_image (review_id, image_url, created_at, updated_at)
			VALUES (?, ?, NOW(6), NOW(6))
			""", review, "https://images.airbob.test/existing-" + index + ".png"));
	}

	private static String reviewPath(long reviewId) {
		return "/api/v1/reviews/" + reviewId;
	}
}
