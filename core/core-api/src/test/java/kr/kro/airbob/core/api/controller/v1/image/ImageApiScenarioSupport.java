package kr.kro.airbob.core.api.controller.v1.image;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.client.s3.S3StorageClient;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.testsupport.ImageStorageContainer;
import kr.kro.airbob.testsupport.MockElasticsearch;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * 숙소와 리뷰의 이미지를 실제 저장소(RustFS)에 직접 올리고 확정하는 시나리오 테스트의 기반
 * 테스트마다 새 회원과 숙소를 만들고 저장소를 비움
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@MockElasticsearch
@ContextConfiguration(initializers = ImageStorageContainer.PropertiesInitializer.class)
abstract class ImageApiScenarioSupport extends ContainerContextTest {

	static final byte[] PNG = {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1};
	static final byte[] JPEG = {(byte)0xFF, (byte)0xD8, (byte)0xFF, (byte)0xE0, 0, 0, 0, 0, 2};
	static final String PNG_TYPE = MediaType.IMAGE_PNG_VALUE;
	static final String JPEG_TYPE = MediaType.IMAGE_JPEG_VALUE;

	private static final AtomicLong LAST_ID = new AtomicLong(1_000);

	private final HttpClient http = HttpClient.newHttpClient();

	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	JsonMapper mapper;
	@Autowired
	private MockMvc mvc;
	@Autowired
	private SessionRedisRepository sessionRedisRepository;
	/** 저장소의 응답을 바꾸거나 호출을 확인하는 자리, 그 밖에는 실제 저장소를 호출 */
	@MockitoSpyBean
	S3StorageClient storage;

	@BeforeEach
	void clearStorage() {
		ImageStorageContainer.shared().clear();
	}

	/** 이미지 API의 경로, 예: /api/v1/reviews/1/images */
	abstract String imagesPath(long targetId);

	/** 세션이 없는 요청은 memberId가 null */
	Response issue(Long memberId, long targetId, String body) {
		return call(memberId, MockMvcRequestBuilders.post(imagesPath(targetId) + "/uploads")
			.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	Response issue(Long memberId, long targetId, NewFile... files) {
		ArrayNode infos = mapper.createArrayNode();
		for (NewFile file : files) {
			infos.addObject().put("content_type", file.contentType()).put("size", file.size());
		}
		return issue(memberId, targetId, mapper.createObjectNode().set("files", infos).toString());
	}

	Response confirm(Long memberId, long targetId, String body) {
		return call(memberId, MockMvcRequestBuilders.post(imagesPath(targetId))
			.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	Response confirm(Long memberId, long targetId, List<String> uploadIds) {
		ArrayNode ids = mapper.createArrayNode();
		uploadIds.forEach(ids::add);
		return confirm(memberId, targetId, mapper.createObjectNode().set("upload_ids", ids).toString());
	}

	/** 예전처럼 파일을 담은 multipart 요청 */
	Response sendMultipart(Long memberId, long targetId) {
		return call(memberId, MockMvcRequestBuilders.multipart(imagesPath(targetId))
			.file(new MockMultipartFile("images", "room.jpg", JPEG_TYPE, JPEG)));
	}

	/** 브라우저처럼 앱을 거치지 않고 업로드 주소로 파일을 보냄, 저장소의 응답 상태 */
	int put(String uploadUrl, String contentType, byte[] content) {
		return send(HttpRequest.newBuilder(URI.create(uploadUrl)).header("Content-Type", contentType)
			.PUT(HttpRequest.BodyPublishers.ofByteArray(content)).build()).statusCode();
	}

	/** 업로드 주소를 한 번에 받아 파일까지 모두 올리고 확정하지 않은 업로드의 ID, 보낸 파일 순서 */
	List<String> upload(long memberId, long targetId, Upload... files) {
		Response issued = issue(memberId, targetId,
			List.of(files).stream().map(file -> new NewFile(file.contentType(), file.content().length))
				.toArray(NewFile[]::new));
		if (issued.status() != 200) {
			throw new AssertionError("Image upload issue failed: " + issued);
		}
		JsonNode uploads = issued.data().get("uploads");
		return IntStream.range(0, files.length).mapToObj(index -> {
			JsonNode upload = uploads.get(index);
			int status = put(upload.get("upload_url").asString(), files[index].contentType(), files[index].content());
			if (status != 200) {
				throw new AssertionError("Image upload failed with " + status);
			}
			return upload.get("upload_id").asString();
		}).toList();
	}

	/** 로그인하지 않은 브라우저처럼 주소를 연 응답 */
	HttpResponse<byte[]> open(String url) {
		return send(HttpRequest.newBuilder(URI.create(url)).build());
	}

	long insertMember() {
		long id = nextId();
		jdbc.update("""
			INSERT INTO member (id, nickname, status, role, email, password, created_at, updated_at)
			VALUES (?, '이미지 회원', 'ACTIVE', 'MEMBER', ?, 'synthetic-password-hash', NOW(6), NOW(6))
			""", id, "image-" + id + "@test.invalid");
		return id;
	}

	/** 게시에 필요한 정보를 모두 갖추고 이미지는 없는 숙소 */
	long insertAccommodation(long hostId, String status) {
		long id = nextId();
		jdbc.update("""
			INSERT INTO address (id, country, city, latitude, longitude, updated_at, street, postal_code)
			VALUES (?, '대한민국', '서울', 37.5, 127.0, NOW(6), '양화로', '04000')
			""", id);
		jdbc.update("""
			INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, updated_at)
			VALUES (?, 4, 0, 0, NOW(6))
			""", id);
		jdbc.update("""
			INSERT INTO accommodation (id, member_id, address_id, occupancy_policy_id, name, accommodation_uid, status,
				base_price, currency, type, check_in_time, check_out_time, time_zone_id, created_at, updated_at,
				description)
			VALUES (?, ?, ?, ?, '이미지 숙소', UUID_TO_BIN(UUID()), ?, 100000, 'KRW', 'HOUSE', '15:00:00', '11:00:00',
				'Asia/Seoul', NOW(6), NOW(6), '설명')
			""", id, hostId, id, id, status);
		return id;
	}

	static long nextId() {
		return LAST_ID.incrementAndGet();
	}

	Response call(Long memberId, AbstractMockHttpServletRequestBuilder<?> request) {
		if (memberId != null) {
			String sessionId = "image-scenario-" + memberId;
			sessionRedisRepository.save(sessionId, memberId);
			request.cookie(new Cookie("SESSION_ID", sessionId));
		}
		try {
			MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
			return new Response(response.getStatus(), mapper.readTree(response.getContentAsString()));
		} catch (Exception exception) {
			throw new IllegalStateException(exception);
		}
	}

	private HttpResponse<byte[]> send(HttpRequest request) {
		try {
			return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
		} catch (IOException exception) {
			throw new IllegalStateException(exception);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(exception);
		}
	}

	/** 발급할 때 알리는 파일의 형식과 크기 */
	record NewFile(String contentType, long size) {
	}

	/** 실제로 올리는 파일 */
	record Upload(String contentType, byte[] content) {
	}

	record Response(int status, JsonNode body) {

		JsonNode data() {
			return body.get("data");
		}

		/** 상태와 오류 코드, 성공이면 코드 자리가 빈 문자열 */
		String outcome() {
			return status + "/" + body.at("/error/code").asString();
		}

		List<String> errorFields() {
			return StreamSupport.stream(body.at("/error/data").spliterator(), false)
				.map(error -> error.get("field").asString())
				.toList();
		}

		/** 확정 응답의 이미지 주소, 붙인 순서 */
		List<String> uploadedImageUrls() {
			return imageUrls(data().get("uploaded_images"));
		}

		static List<String> imageUrls(JsonNode images) {
			return StreamSupport.stream(images.spliterator(), false)
				.map(image -> image.get("image_url").asString())
				.toList();
		}
	}
}
