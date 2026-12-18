package kr.kro.airbob.core.domain.wishlist;

import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 위시리스트 명세 시나리오를 HTTP 요청과 실제 MySQL·Redis로 확인하는 테스트의 기반
 * 세션 필터 대신 UserContext로 요청 회원을 정하고 컨트롤러·입력 검증·예외 처리·서비스·쿼리를 함께 실행
 * 테스트마다 위시리스트·숙소·주소·인원 정책·회원 행을 비우고 회원 넷(본인, 다른 회원, 호스트, 관리자)으로 시작
 */
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@MockElasticsearchAndS3
abstract class WishlistApiScenarioSupport extends ContainerContextTest {

	static final String WISHLISTS = "/api/v1/members/wishlists";
	static final long OWNER = 10L;
	static final long OTHER = 20L;
	static final long HOST = 30L;
	static final long ADMIN = 40L;

	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	private WebApplicationContext context;
	@Autowired
	private JsonMapper jsonMapper;
	private MockMvc mvc;

	@BeforeEach
	void setUpScenario() {
		mvc = MockMvcBuilders.webAppContextSetup(context).build();
		for (String table : List.of("wishlist_accommodation", "wishlist", "accommodation_review_summary",
			"accommodation", "address", "occupancy_policy", "member")) {
			jdbc.update("DELETE FROM " + table);
		}
		jdbc.update(
			"""
				INSERT INTO member (id, nickname, status, role, updated_at, email, password, created_at)
				VALUES (?, '본인', 'ACTIVE', 'MEMBER', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', NOW(6)), (?, '다른 회원', 'ACTIVE', 'MEMBER', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', NOW(6)),
					(?, '호스트', 'ACTIVE', 'MEMBER', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', NOW(6)), (?, '관리자', 'ACTIVE', 'ADMIN', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', NOW(6))
				""",
			OWNER, OTHER, HOST, ADMIN);
	}

	@AfterEach
	void clearUser() {
		UserContext.clear();
	}

	Response call(long memberId, MockHttpServletRequestBuilder request) {
		UserContext.set(new UserInfo(memberId));
		try {
			MvcResult result = mvc.perform(request).andReturn();
			String body = result.getResponse().getContentAsString();
			return new Response(result.getResponse().getStatus(),
				body.isEmpty() ? jsonMapper.missingNode() : jsonMapper.readTree(body),
				result.getResponse().getHeader("Allow"));
		} catch (Exception exception) {
			throw new IllegalStateException(exception);
		} finally {
			UserContext.clear();
		}
	}

	Response get(long memberId, String uri) {
		return call(memberId, MockMvcRequestBuilders.get(uri));
	}

	Response post(long memberId, String uri, Object body) {
		return call(memberId,
			MockMvcRequestBuilders.post(uri).contentType(MediaType.APPLICATION_JSON).content(json(body)));
	}

	Response patch(long memberId, String uri, Object body) {
		return call(memberId,
			MockMvcRequestBuilders.patch(uri).contentType(MediaType.APPLICATION_JSON).content(json(body)));
	}

	Response delete(long memberId, String uri) {
		return call(memberId, MockMvcRequestBuilders.delete(uri));
	}

	String json(Object body) {
		return body instanceof String text ? text : jsonMapper.writeValueAsString(body);
	}

	long createWishlist(long memberId, String name) {
		Response response = post(memberId, WISHLISTS, Map.of("name", name));
		return response.successId();
	}

	/** 목록에 숙소를 추가하고 연결 ID를 돌려줌(성공 상태 값은 따로 단언) */
	long add(long memberId, long wishlistId, long accommodationId) {
		return addRequest(memberId, wishlistId, accommodationId).successId();
	}

	Response addRequest(long memberId, long wishlistId, long accommodationId) {
		return post(memberId, WISHLISTS + "/" + wishlistId + "/accommodations",
			Map.of("accommodation_id", accommodationId));
	}

	Response changeMemo(long memberId, long wishlistAccommodationId, String memo) {
		return patch(memberId, WISHLISTS + "/accommodations/" + wishlistAccommodationId, Map.of("memo", memo));
	}

	Response remove(long memberId, long wishlistAccommodationId) {
		return delete(memberId, WISHLISTS + "/accommodations/" + wishlistAccommodationId);
	}

	Response list(long memberId, String query) {
		return get(memberId, WISHLISTS + query);
	}

	Response detail(long memberId, long wishlistId, String query) {
		return get(memberId, WISHLISTS + "/" + wishlistId + "/accommodations" + query);
	}

	Response membership(long memberId, String query) {
		return get(memberId, WISHLISTS + "/membership" + query);
	}

	/** 본인 목록 조회(최대 50개)에서 그 목록의 항목 */
	JsonNode summary(long memberId, long wishlistId, String query) {
		Response response = list(memberId, "?size=50" + query);
		return StreamSupport.stream(response.data().get("wishlists").spliterator(), false)
			.filter(item -> item.get("id").asLong() == wishlistId)
			.findFirst()
			.orElseThrow(() -> new AssertionError("목록 조회에 위시리스트 " + wishlistId + "이 없음"));
	}

	/** 상세 조회(최대 50건)의 연결 ID 순서 */
	List<Long> detailIds(long memberId, long wishlistId) {
		return ids(detail(memberId, wishlistId, "?size=50").data().get("wishlist_accommodations"),
			"wishlist_accommodation_id");
	}

	/** 상세 조회(최대 50건)에서 그 연결의 항목, 없으면 missing 노드 */
	JsonNode detailItem(long memberId, long wishlistId, long wishlistAccommodationId) {
		JsonNode items = detail(memberId, wishlistId, "?size=50").data().get("wishlist_accommodations");
		return StreamSupport.stream(items.spliterator(), false)
			.filter(item -> item.get("wishlist_accommodation_id").asLong() == wishlistAccommodationId)
			.findFirst()
			.orElse(jsonMapper.missingNode());
	}

	/** 최근 본 숙소에 기록한 뒤 그 숙소의 is_in_wishlist(목록에 없으면 실패) */
	boolean isInWishlistAfterViewing(long memberId, long accommodationId) {
		post(memberId, "/api/v1/members/recently-viewed/" + accommodationId, "");
		JsonNode items = get(memberId, "/api/v1/members/recently-viewed").data().get("accommodations");
		return StreamSupport.stream(items.spliterator(), false)
			.filter(item -> item.get("accommodation_id").asLong() == accommodationId)
			.findFirst()
			.orElseThrow(() -> new AssertionError("최근 본 숙소에 " + accommodationId + "이 없음"))
			.get("is_in_wishlist").asBoolean();
	}

	List<Long> ids(JsonNode array, String field) {
		return StreamSupport.stream(array.spliterator(), false).map(item -> item.get(field).asLong()).toList();
	}

	/**
	 * 숙소마다 같은 ID의 주소·인원 정책을 먼저 넣어 연결
	 * 게시 숙소에 둘 다 필수이고 숙소끼리 공유 불가, 나중에 게시로 바꿔도 제약을 지키도록 모든 상태에 연결
	 */
	void insertAccommodation(long id, String status, String thumbnailUrl) {
		jdbc.update("""
			INSERT INTO address (id, country, city, district, updated_at, street, postal_code, latitude, longitude)
			VALUES (?, '대한민국', '서울', '마포구', NOW(6), '양화로', '04000', 37.5665, 126.978)
			""", id);
		jdbc.update("""
			INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, updated_at)
			VALUES (?, 2, 0, 0, NOW(6))
			""", id);
		jdbc.update("""
			INSERT INTO accommodation
				(id, name, member_id, address_id, occupancy_policy_id, thumbnail_url, status, accommodation_uid,
				check_in_time, check_out_time, time_zone_id, updated_at, currency, created_at, description, type,
				base_price)
			VALUES (?, '서울 하우스', ?, ?, ?, ?, ?, UUID_TO_BIN(UUID()), '15:00:00', '11:00:00', 'Asia/Seoul',
				NOW(6), 'KRW', NOW(6), '설명', 'HOUSE', 100000)
			""", id, HOST, id, id, thumbnailUrl, status);
	}

	void insertPublished(long id) {
		insertAccommodation(id, "PUBLISHED", "/stay-" + id + ".jpg");
	}

	void changeStatus(long accommodationId, String status) {
		jdbc.update("UPDATE accommodation SET status = ? WHERE id = ?", status, accommodationId);
	}

	String storedMemo(long wishlistAccommodationId) {
		return jdbc.queryForObject("SELECT memo FROM wishlist_accommodation WHERE id = ?", String.class,
			wishlistAccommodationId);
	}

	int linkCount(long wishlistId) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM wishlist_accommodation WHERE wishlist_id = ?",
			Integer.class, wishlistId);
	}

	record Response(int status, JsonNode body, String allow) {

		JsonNode data() {
			return body.get("data");
		}

		String code() {
			return body.at("/error/code").asString();
		}

		List<String> reasons() {
			return StreamSupport.stream(body.at("/error/data").spliterator(), false)
				.map(error -> error.get("reason").asString())
				.toList();
		}

		long successId() {
			if (status < 200 || status >= 300) {
				throw new AssertionError("성공 응답이 아님: " + status + " " + body);
			}
			return data().get("id").asLong();
		}
	}
}
