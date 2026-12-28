package kr.kro.airbob.core.api.controller.v1.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.BDDMockito.then;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import kr.kro.airbob.testsupport.ImageStorageContainer;
import tools.jackson.databind.JsonNode;

/** 숙소 이미지의 업로드 주소 발급, 직접 업로드, 확정 시나리오 */
@DisplayName("숙소 이미지 API")
class AccommodationImageApiIntegrationTest extends ImageApiScenarioSupport {

	private long host;
	private long accommodation;

	@Override
	String imagesPath(long accommodationId) {
		return "/api/v1/accommodations/" + accommodationId + "/images";
	}

	@BeforeEach
	void setUp() {
		host = insertMember();
		accommodation = insertAccommodation(host, "DRAFT");
	}

	@Test
	@DisplayName("세 장의 주소를 받으면 200과 서로 다른 upload_id와 upload_url 세 쌍, 10분 뒤의 UTC 만료 시각을 받고 숙소의 사진은 그대로 0장이다")
	void issuesUploadUrls() {
		Response response = issue(host, accommodation, new NewFile(JPEG_TYPE, JPEG.length),
			new NewFile(JPEG_TYPE, 1_000), new NewFile(PNG_TYPE, PNG.length));

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.data().propertyNames()).containsExactly("uploads", "expires_at");
		List<JsonNode> uploads = StreamSupport.stream(response.data().get("uploads").spliterator(), false).toList();
		assertThat(uploads).hasSize(3)
			.allSatisfy(upload -> assertThat(upload.propertyNames()).containsExactly("upload_id", "upload_url"));
		assertThat(uploads).extracting(upload -> upload.get("upload_id").asString()).doesNotHaveDuplicates()
			.allSatisfy(uploadId -> assertThat(UUID.fromString(uploadId)).hasToString(uploadId));
		assertThat(uploads).extracting(upload -> upload.get("upload_url").asString()).doesNotHaveDuplicates();
		assertThat(response.data().get("expires_at").asString()).endsWith("Z");
		assertThat(Instant.parse(response.data().get("expires_at").asString()))
			.isCloseTo(Instant.now().plus(10, ChronoUnit.MINUTES), within(30, ChronoUnit.SECONDS));
		assertThat(hostImageUrls(accommodation)).isEmpty();
	}

	@Test
	@DisplayName("업로드 주소는 보낸 파일 순서라, 첫 주소는 첫 파일만 받고 다른 파일은 403으로 거절한다")
	void issuesUploadUrlsInFileOrder() {
		JsonNode uploads = issue(host, accommodation, new NewFile(PNG_TYPE, PNG.length),
			new NewFile(JPEG_TYPE, JPEG.length)).data().get("uploads");
		String first = uploads.get(0).get("upload_url").asString();
		String second = uploads.get(1).get("upload_url").asString();

		assertThat(put(first, JPEG_TYPE, JPEG)).isEqualTo(403);
		assertThat(put(first, PNG_TYPE, PNG)).isEqualTo(200);
		assertThat(put(second, JPEG_TYPE, JPEG)).isEqualTo(200);

		assertThat(ImageStorageContainer.shared().keys("")).containsExactlyInAnyOrder(
			temporaryKey(accommodation, uploads.get(0).get("upload_id").asString()),
			temporaryKey(accommodation, uploads.get(1).get("upload_id").asString()));
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', value = {
		"{}                                                  | files가 없음            | files",
		"{\"files\":null}                                    | files가 null           | files",
		"{\"files\":[]}                                      | files가 빈 배열          | files",
		"{\"files\":[null]}                                  | 파일이 null             | files[0]",
		"{\"files\":[{\"content_type\":\"image/png\",\"size\":9},{\"content_type\":\"image/png\"}] } | 한 파일의 size가 없음 | files[1].size",
		"{\"files\":[{\"size\":9}]}                          | 한 파일의 content_type이 없음 | files[0].content_type"
	})
	@DisplayName("파일 정보를 빠뜨리면 400(C001)이고 error.data에 그 필드가 담긴다")
	void rejectsMissingFileInfo(String body, String label, String field) {
		Response response = issue(host, accommodation, body);

		assertThat(response.outcome()).isEqualTo("400/C001");
		assertThat(response.errorFields()).containsExactly(field);
	}

	@ParameterizedTest(name = "{0}바이트이면 {1}")
	@CsvSource({"0, 400/I007", "1, 200/", "10485760, 200/", "10485761, 413/I009"})
	@DisplayName("업로드 주소는 1바이트부터 10MiB까지의 파일에만 발급한다")
	void issuesOnlyForAcceptableSize(long size, String outcome) {
		assertThat(issue(host, accommodation, new NewFile(JPEG_TYPE, size)).outcome()).isEqualTo(outcome);
	}

	@Test
	@DisplayName("JPEG와 GIF의 주소를 함께 요청하면 400(I003)이고 JPEG의 주소도 받지 못하며, 없는 숙소보다 파일을 먼저 거절한다")
	void issuesNothingWhenAnyFileIsUnsupported() {
		NewFile[] files = {new NewFile(JPEG_TYPE, JPEG.length), new NewFile("image/gif", 9)};

		Response response = issue(host, accommodation, files);

		assertThat(response.outcome()).isEqualTo("400/I003");
		assertThat(response.data().isNull()).isTrue();
		assertThat(issue(host, nextId(), files).outcome()).isEqualTo("400/I003");
		then(storage).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("다른 호스트의 숙소와 삭제된 숙소에는 발급과 확정이 모두 404(A001)이고 저장소를 부르지 않는다")
	void rejectsAccommodationThatIsNotOwned() {
		long othersAccommodation = insertAccommodation(insertMember(), "DRAFT");
		long deletedAccommodation = insertAccommodation(host, "DELETED");

		for (long target : List.of(othersAccommodation, deletedAccommodation, nextId())) {
			assertThat(issue(host, target, new NewFile(PNG_TYPE, PNG.length)).outcome()).isEqualTo("404/A001");
			assertThat(confirm(host, target, List.of(UUID.randomUUID().toString())).outcome()).isEqualTo("404/A001");
		}

		then(storage).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("세션이 없으면 발급과 확정이 모두 401(M004)이다")
	void rejectsRequestsWithoutSession() {
		assertThat(issue(null, accommodation, new NewFile(PNG_TYPE, PNG.length)).outcome()).isEqualTo("401/M004");
		assertThat(confirm(null, accommodation, List.of(UUID.randomUUID().toString())).outcome())
			.isEqualTo("401/M004");
	}

	@Test
	@DisplayName("세 장을 확정하면 201과 보낸 순서의 사진을 받고, 각 주소에서 올린 파일이 나오며 첫 사진이 대표가 되고 임시 파일은 남지 않는다")
	void confirmsUploadsInRequestOrder() {
		byte[] third = changeLastByte(JPEG);
		List<String> uploadIds = upload(host, accommodation, new Upload(JPEG_TYPE, JPEG), new Upload(PNG_TYPE, PNG),
			new Upload(JPEG_TYPE, third));

		// 올린 순서가 아니라 확정에 보낸 순서를 따르는지 보도록 뒤집어 보냄
		Response response = confirm(host, accommodation, uploadIds.reversed());

		assertThat(response.status()).isEqualTo(201);
		assertThat(response.data().propertyNames()).containsExactly("uploaded_images");
		assertThat(response.data().get("uploaded_images")).allSatisfy(
			image -> assertThat(image.propertyNames()).containsExactly("id", "image_url"));
		List<String> imageUrls = response.uploadedImageUrls();
		assertThat(imageUrls).extracting(url -> open(url).body()).containsExactly(third, PNG, JPEG);
		assertThat(hostImageUrls(accommodation)).isEqualTo(imageUrls);
		assertThat(jdbc.queryForObject("SELECT thumbnail_url FROM accommodation WHERE id = ?", String.class,
			accommodation)).isEqualTo(imageUrls.getFirst());
		assertThat(ImageStorageContainer.shared().keys("")).hasSize(3)
			.allMatch(key -> key.startsWith("accommodationInfos/" + accommodation + "/"));
	}

	@Test
	@DisplayName("이미 조회한 게시 숙소의 공개 상세에는 새 사진을 확정한 직후부터 그 사진이 함께 나온다")
	void showsConfirmedImageInPublicDetail() {
		long published = insertAccommodation(host, "PUBLISHED");
		String first = attach(published, PNG).getFirst();
		assertThat(publicImageUrls(published)).containsExactly(first);

		String second = attach(published, JPEG).getFirst();

		assertThat(publicImageUrls(published)).containsExactly(first, second);
	}

	@Test
	@DisplayName("image/jpeg로 발급받은 주소에 텍스트를 올려 확정하면 400(I003)이고 숙소의 사진은 그대로다")
	void rejectsFileThatIsNotImage() {
		List<String> uploadIds = upload(host, accommodation, new Upload(JPEG_TYPE, text()));

		assertThat(confirm(host, accommodation, uploadIds).outcome()).isEqualTo("400/I003");

		assertThat(hostImageUrls(accommodation)).isEmpty();
	}

	@Test
	@DisplayName("주소만 받고 올리지 않은 채 확정하면 409(I011)이고 숙소의 사진은 그대로다")
	void rejectsConfirmationWithoutUpload() {
		String uploadId = issue(host, accommodation, new NewFile(PNG_TYPE, PNG.length))
			.data().at("/uploads/0/upload_id").asString();

		assertThat(confirm(host, accommodation, List.of(uploadId)).outcome()).isEqualTo("409/I011");

		assertThat(hostImageUrls(accommodation)).isEmpty();
	}

	@Test
	@DisplayName("세 장 중 두 번째가 이미지가 아니면 400(I003)으로 하나도 붙지 않고, 그것을 뺀 두 장은 다시 올리지 않고 확정할 수 있다")
	void attachesNothingWhenAnyFileIsRejected() {
		List<String> uploadIds = upload(host, accommodation, new Upload(PNG_TYPE, PNG), new Upload(PNG_TYPE, text()),
			new Upload(JPEG_TYPE, JPEG));

		assertThat(confirm(host, accommodation, uploadIds).outcome()).isEqualTo("400/I003");
		assertThat(hostImageUrls(accommodation)).isEmpty();
		Response retried = confirm(host, accommodation, List.of(uploadIds.getFirst(), uploadIds.getLast()));

		assertThat(retried.status()).isEqualTo(201);
		assertThat(hostImageUrls(accommodation)).hasSize(2).isEqualTo(retried.uploadedImageUrls());
	}

	@Test
	@DisplayName("자기의 다른 숙소에서 발급한 업로드를 확정하면 409(I011)이고, 발급받은 숙소에는 확정할 수 있다")
	void rejectsUploadOfAnotherAccommodation() {
		long other = insertAccommodation(host, "DRAFT");
		List<String> uploadIds = upload(host, accommodation, new Upload(PNG_TYPE, PNG));

		assertThat(confirm(host, other, uploadIds).outcome()).isEqualTo("409/I011");

		assertThat(hostImageUrls(other)).isEmpty();
		assertThat(confirm(host, accommodation, uploadIds).status()).isEqualTo(201);
	}

	@Test
	@DisplayName("이미 확정한 업로드를 다시 확정하면 409(I011)이고 사진은 한 장 그대로다")
	void rejectsConfirmedUpload() {
		List<String> uploadIds = upload(host, accommodation, new Upload(PNG_TYPE, PNG));
		List<String> attached = confirm(host, accommodation, uploadIds).uploadedImageUrls();

		assertThat(confirm(host, accommodation, uploadIds).outcome()).isEqualTo("409/I011");

		assertThat(hostImageUrls(accommodation)).hasSize(1).isEqualTo(attached);
	}

	@Test
	@DisplayName("확정한 뒤 만료 전 주소에 다른 파일을 올려도 붙은 사진은 그대로고, 같은 업로드를 다시 확정하면 새 사진으로 한 장 더 붙는다")
	void confirmsReuploadedFileAsNewImage() {
		JsonNode issued = issue(host, accommodation, new NewFile(PNG_TYPE, PNG.length)).data().at("/uploads/0");
		String uploadUrl = issued.get("upload_url").asString();
		List<String> uploadIds = List.of(issued.get("upload_id").asString());
		byte[] reuploaded = changeLastByte(PNG);

		assertThat(put(uploadUrl, PNG_TYPE, PNG)).isEqualTo(200);
		String first = confirm(host, accommodation, uploadIds).uploadedImageUrls().getFirst();
		assertThat(put(uploadUrl, PNG_TYPE, reuploaded)).isEqualTo(200);
		assertThat(open(first).body()).isEqualTo(PNG);
		Response second = confirm(host, accommodation, uploadIds);

		assertThat(second.status()).isEqualTo(201);
		assertThat(hostImageUrls(accommodation)).containsExactly(first, second.uploadedImageUrls().getFirst());
		assertThat(open(first).body()).isEqualTo(PNG);
		assertThat(open(second.uploadedImageUrls().getFirst()).body()).isEqualTo(reuploaded);
	}

	@ParameterizedTest(name = "{1}")
	@CsvSource(delimiter = '|', value = {
		"{}                         | upload_ids가 없음     | 400/C001 | upload_ids",
		"{\"upload_ids\":null}      | upload_ids가 null    | 400/C001 | upload_ids",
		"{\"upload_ids\":[]}        | upload_ids가 빈 배열   | 400/C001 | upload_ids",
		"{\"upload_ids\":[null]}    | 값이 null            | 400/C001 | upload_ids[0]",
		"{\"upload_ids\":[\"room.png\"]} | UUID가 아닌 값   | 400/C004 | upload_ids[0]"
	})
	@DisplayName("upload_ids가 없거나 비었으면 400(C001), UUID가 아니면 400(C004)이고 error.data에 그 필드가 담긴다")
	void rejectsInvalidUploadIds(String body, String label, String outcome, String field) {
		Response response = confirm(host, accommodation, body);

		assertThat(response.outcome()).isEqualTo(outcome);
		assertThat(response.errorFields()).containsExactly(field);
	}

	@Test
	@DisplayName("upload_ids에 같은 값을 두 번 넣으면 400(C001)이고 아무것도 붙지 않는다")
	void rejectsDuplicateUploadIds() {
		String uploadId = upload(host, accommodation, new Upload(PNG_TYPE, PNG)).getFirst();

		Response response = confirm(host, accommodation, List.of(uploadId, uploadId.toUpperCase()));

		assertThat(response.outcome()).isEqualTo("400/C001");
		assertThat(response.errorFields()).containsExactly("upload_ids");
		assertThat(hostImageUrls(accommodation)).isEmpty();
	}

	@Test
	@DisplayName("사진이 28장인 숙소에 두 장의 발급은 200, 세 장의 발급은 409(I010)이다")
	void limitsImagesWhenIssuing() {
		insertImages(accommodation, 28);
		NewFile file = new NewFile(PNG_TYPE, PNG.length);

		assertThat(issue(host, accommodation, file, file).status()).isEqualTo(200);
		assertThat(issue(host, accommodation, file, file, file).outcome()).isEqualTo("409/I010");
	}

	@ParameterizedTest(name = "{0}개이면 {1}")
	@CsvSource({"100, 409/I010", "101, 400/C001"})
	@DisplayName("한 요청의 파일과 업로드 ID는 100개까지 사진 수로 판정하고, 넘으면 목록의 개수 오류로 거절한다")
	void limitsListSizeBeforeImageCount(int count, String outcome) {
		NewFile[] files = Collections.nCopies(count, new NewFile(PNG_TYPE, PNG.length)).toArray(NewFile[]::new);
		List<String> uploadIds = Stream.generate(() -> UUID.randomUUID().toString()).limit(count).toList();

		assertThat(issue(host, accommodation, files).outcome()).isEqualTo(outcome);
		assertThat(confirm(host, accommodation, uploadIds).outcome()).isEqualTo(outcome);

		then(storage).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("30장째를 붙인 확정을 다시 보내면 409(I011)보다 사진 수의 409(I010)가 먼저이고 사진은 30장 그대로다")
	void reportsImageLimitBeforeConfirmedUpload() {
		insertImages(accommodation, 29);
		List<String> uploadIds = upload(host, accommodation, new Upload(PNG_TYPE, PNG));
		assertThat(confirm(host, accommodation, uploadIds).status()).isEqualTo(201);

		assertThat(confirm(host, accommodation, uploadIds).outcome()).isEqualTo("409/I010");

		assertThat(hostImageUrls(accommodation)).hasSize(30);
	}

	@Test
	@DisplayName("확정하지 않은 파일은 호스트의 상세에 나오지 않고 공개 주소로도 열리지 않는다")
	void hidesUnconfirmedFile() {
		String uploadId = upload(host, accommodation, new Upload(PNG_TYPE, PNG)).getFirst();

		assertThat(hostImageUrls(accommodation)).isEmpty();
		assertThat(open(publicUrl(temporaryKey(accommodation, uploadId))).statusCode()).isEqualTo(403);
	}

	@Test
	@DisplayName("예전처럼 파일을 담은 multipart를 확정 API에 보내면 415(C011)이고 숙소의 사진은 그대로다")
	void rejectsMultipart() {
		assertThat(sendMultipart(host, accommodation).outcome()).isEqualTo("415/C011");

		assertThat(hostImageUrls(accommodation)).isEmpty();
		then(storage).shouldHaveNoInteractions();
	}

	/** 한 장을 올리고 확정까지 마친 이미지 주소 */
	private List<String> attach(long accommodationId, byte[] content) {
		String contentType = content == PNG ? PNG_TYPE : JPEG_TYPE;
		Response response = confirm(host, accommodationId,
			upload(host, accommodationId, new Upload(contentType, content)));
		assertThat(response.status()).isEqualTo(201);
		return response.uploadedImageUrls();
	}

	/** 호스트가 보는 숙소 상세의 사진 */
	private List<String> hostImageUrls(long accommodationId) {
		return imageUrls("/api/v1/profile/host/accommodations/" + accommodationId, host);
	}

	/** 로그인하지 않고 보는 공개 상세의 사진 */
	private List<String> publicImageUrls(long accommodationId) {
		return imageUrls("/api/v1/accommodations/" + accommodationId, null);
	}

	private List<String> imageUrls(String path, Long memberId) {
		Response response = call(memberId, MockMvcRequestBuilders.get(path));
		assertThat(response.status()).isEqualTo(200);
		return Response.imageUrls(response.data().get("images"));
	}

	/** 저장소에 파일이 없는 이미지 행만 추가 */
	private void insertImages(long accommodationId, int count) {
		IntStream.range(0, count).forEach(index -> jdbc.update("""
			INSERT INTO accommodation_image (accommodation_id, image_url, created_at, updated_at)
			VALUES (?, ?, NOW(6), NOW(6))
			""", accommodationId, "https://images.airbob.test/existing-" + index + ".png"));
	}

	private static String temporaryKey(long accommodationId, String uploadId) {
		return "uploads/accommodationInfos/" + accommodationId + "/" + uploadId;
	}

	private static String publicUrl(String key) {
		return ImageStorageContainer.shared().endpoint() + "/" + ImageStorageContainer.BUCKET + "/" + key;
	}

	private static byte[] text() {
		return "이미지가 아닌 텍스트".getBytes(StandardCharsets.UTF_8);
	}

	private static byte[] changeLastByte(byte[] file) {
		byte[] changed = file.clone();
		changed[changed.length - 1]++;
		return changed;
	}
}
