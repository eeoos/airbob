package kr.kro.airbob.core.api.controller.v1.coupon;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import kr.kro.airbob.client.s3.S3StorageClient;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.ImageStorageContainer;

/**
 * 이벤트 이미지를 실제 저장소(RustFS)에 직접 올리고 확정하는 시나리오 테스트의 기반
 * 이벤트 ID는 테스트 클래스마다 다시 1부터라, 앞 클래스의 파일이 섞이지 않게 테스트마다 저장소를 비움
 */
@TestPropertySource(properties = "spring.cloud.aws.s3.enabled=true")
@ContextConfiguration(initializers = ImageStorageContainer.PropertiesInitializer.class)
abstract class PromotionImageApiScenarioSupport extends CouponApiScenarioSupport {

	static final byte[] PNG = {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1};
	static final byte[] JPEG = {(byte)0xFF, (byte)0xD8, (byte)0xFF, (byte)0xE0, 0, 0, 0, 0, 2};

	private static final CouponRedisFixture REDIS = new CouponRedisFixture(CouponRedisContainer.shared());

	private final HttpClient http = HttpClient.newHttpClient();
	/** 저장소의 실패를 끼워 넣거나 호출을 확인하는 자리, 그 밖에는 실제 저장소를 호출 */
	@MockitoSpyBean
	S3StorageClient storage;

	@DynamicPropertySource
	static void registerSharedCouponRedis(DynamicPropertyRegistry registry) {
		registerCouponRedis(registry, CouponRedisContainer.shared());
	}

	@Override
	CouponRedisFixture redis() {
		return REDIS;
	}

	@BeforeEach
	void clearStorage() {
		ImageStorageContainer.shared().clear();
	}

	Response issueImageUpload(long promotionId, String body) {
		return call(ADMIN,
			json(MockMvcRequestBuilders.post(ADMIN_PROMOTIONS + "/{id}/image/uploads", promotionId), body));
	}

	Response issueImageUpload(long promotionId, String contentType, long size) {
		return issueImageUpload(promotionId, "{\"content_type\":\"%s\",\"size\":%d}".formatted(contentType, size));
	}

	/** 브라우저처럼 앱을 거치지 않고 업로드 주소로 파일을 보냄, 저장소의 응답 상태 */
	int put(String uploadUrl, String contentType, byte[] file) {
		return send(HttpRequest.newBuilder(URI.create(uploadUrl)).header("Content-Type", contentType)
			.PUT(HttpRequest.BodyPublishers.ofByteArray(file)).build()).statusCode();
	}

	/** 업로드 주소를 받아 파일까지 올리고 확정하지 않은 업로드의 ID */
	String uploadFile(long promotionId, String contentType, byte[] file) {
		Response issued = issueImageUpload(promotionId, contentType, file.length);
		if (issued.status() != 200 || put(issued.data().get("upload_url").asString(), contentType, file) != 200) {
			throw new AssertionError("Promotion image upload failed: " + issued);
		}
		return issued.data().get("upload_id").asString();
	}

	Response confirmImage(long promotionId, String uploadId) {
		return requestImageConfirmation(promotionId, "{\"upload_id\":\"%s\"}".formatted(uploadId));
	}

	Response requestImageConfirmation(long promotionId, String body) {
		return call(ADMIN, json(MockMvcRequestBuilders.post(ADMIN_PROMOTIONS + "/{id}/image", promotionId), body));
	}

	/** 발급, 업로드, 확정을 차례로 마친 확정 응답 */
	Response uploadPromotionImage(long promotionId) {
		return confirmImage(promotionId, uploadFile(promotionId, "image/png", PNG));
	}

	/** 이벤트의 최종 경로에 남은 파일의 키 */
	List<String> storedFiles(long promotionId) {
		return ImageStorageContainer.shared().keys("promotions/" + promotionId + "/");
	}

	HttpResponse<byte[]> send(HttpRequest request) {
		try {
			return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
		} catch (IOException exception) {
			throw new IllegalStateException(exception);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(exception);
		}
	}
}
