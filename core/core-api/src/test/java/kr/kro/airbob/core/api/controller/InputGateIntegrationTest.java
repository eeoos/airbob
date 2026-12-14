package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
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
 * 입력 관문이 거절한 요청이 저장된 데이터를 바꾸지 않는지 실제 MySQL·Redis로 확인(IN0-07, IN0-13, IN0-14)
 * 형식 오류 거절과 데이터 불변은 서비스까지 실행되는 앱 전체에서만 함께 보이므로 이 층
 * 세션 필터 대신 UserContext로 요청 회원을 정하고 컨트롤러·관문·예외 처리·서비스·쿼리를 함께 실행
 */
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@MockElasticsearchAndS3
@DisplayName("입력 관문 거절의 데이터 불변 통합 테스트")
class InputGateIntegrationTest extends ContainerContextTest {

	private static final long MEMBER = 7L;
	private static final long ACCOMMODATION = 31L;
	private static final long WISHLIST = 51L;
	private static final String HISTORY_KEY = "recently_viewed:" + MEMBER;

	@Autowired
	private WebApplicationContext context;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private StringRedisTemplate redis;
	@Autowired
	private JsonMapper jsonMapper;
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).build();
		redis.delete(HISTORY_KEY);
		for (String table : List.of("wishlist_accommodation", "wishlist", "accommodation_review_summary",
			"accommodation", "address", "member")) {
			jdbc.update("DELETE FROM " + table);
		}
		jdbc.update("""
			INSERT INTO member (id, nickname, status, role, updated_at)
			VALUES (?, '입력 확인', 'ACTIVE', 'MEMBER', NOW(6))
			""", MEMBER);
		jdbc.update("""
			INSERT INTO address (id, country, city, district, updated_at)
			VALUES (21, '대한민국', '서울', '마포구', NOW(6))
			""");
		jdbc.update("""
			INSERT INTO accommodation
				(id, name, member_id, address_id, thumbnail_url, status, accommodation_uid,
				check_in_time, check_out_time, time_zone_id, updated_at)
			VALUES (?, '서울 하우스', ?, 21, '/stay.jpg', 'PUBLISHED', UUID_TO_BIN(UUID()),
				'15:00:00', '11:00:00', 'Asia/Seoul', NOW(6))
			""", ACCOMMODATION, MEMBER);
		jdbc.update("""
			INSERT INTO wishlist (id, name, member_id, status, created_at, updated_at)
			VALUES (?, '여름 여행', ?, 'ACTIVE', NOW(6), NOW(6))
			""", WISHLIST, MEMBER);
	}

	@AfterEach
	void clearUser() {
		UserContext.clear();
	}

	@Test
	@DisplayName("최근 본 숙소 목록 조회가 형식 오류로 거절되면 게시 중단한 숙소의 기록을 정리하지 않는다")
	void keepsHistoryWhenRecentlyViewedReadIsRejected() throws Exception {
		redis.opsForZSet().add(HISTORY_KEY, String.valueOf(ACCOMMODATION), 1_000L);
		jdbc.update("UPDATE accommodation SET status = 'UNPUBLISHED' WHERE id = ?", ACCOMMODATION);

		MockHttpServletResponse rejected = call(get("/api/v1/members/recently-viewed?x2_unknown=1"));
		jdbc.update("UPDATE accommodation SET status = 'PUBLISHED' WHERE id = ?", ACCOMMODATION);
		MockHttpServletResponse read = call(get("/api/v1/members/recently-viewed"));

		assertError(rejected, 400, "C001");
		assertThat(read.getStatus()).isEqualTo(200);
		assertThat(body(read).at("/data/accommodations/0/accommodation_id").asLong()).isEqualTo(ACCOMMODATION);
	}

	@Test
	@DisplayName("최근 본 숙소 기록은 0 이하·형식이 틀린 숙소 ID를 존재 확인 없이도 기록하지 않는다")
	void doesNotRecordRejectedRecentlyViewedIds() throws Exception {
		assertError(call(post("/api/v1/members/recently-viewed/0", null)), 400, "C001");
		assertError(call(post("/api/v1/members/recently-viewed/-5", null)), 400, "C001");
		assertError(call(post("/api/v1/members/recently-viewed/%2B5", null)), 400, "C004");

		assertThat(redis.opsForZSet().size(HISTORY_KEY)).isZero();
	}

	@Test
	@DisplayName("등록되지 않은 쿼리로 거절한 위시리스트 변경은 이름·연결·삭제 상태를 바꾸지 않는다")
	void keepsWishlistWhenMutationIsRejected() throws Exception {
		assertError(call(patch("/api/v1/members/wishlists/" + WISHLIST + "?x2_unknown=1", "{\"name\":\"새 이름\"}")),
			400, "C001");
		assertError(call(post("/api/v1/members/wishlists/" + WISHLIST + "/accommodations?memberId=" + MEMBER,
			"{\"accommodation_id\":" + ACCOMMODATION + "}")), 400, "C001");
		assertError(call(MockMvcRequestBuilders.request(HttpMethod.DELETE,
			URI.create("/api/v1/members/wishlists/" + WISHLIST + "?x2_unknown="))), 400, "C001");

		assertThat(jdbc.queryForObject("SELECT name FROM wishlist WHERE id = ?", String.class, WISHLIST))
			.isEqualTo("여름 여행");
		assertThat(jdbc.queryForObject("SELECT status FROM wishlist WHERE id = ?", String.class, WISHLIST))
			.isEqualTo("ACTIVE");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist_accommodation", Integer.class)).isZero();
	}

	@Test
	@DisplayName("고정 경로 이름에 지원하지 않는 메서드로 보낸 위시리스트 변경은 405이고 목록을 바꾸지 않는다")
	void keepsWishlistsWhenFixedPathMethodIsRejected() throws Exception {
		MockHttpServletResponse response = call(patch("/api/v1/members/wishlists/membership", "{\"name\":\"새 이름\"}"));

		assertError(response, 405, "C002");
		assertThat(jdbc.queryForList("SELECT name FROM wishlist", String.class)).containsExactly("여름 여행");
	}

	@Test
	@DisplayName("본문 없는 숙소 생성에 회원 ID만 든 본문을 보내면 회원 ID를 무시하지 않고 400(C001)이며 초안을 만들지 않는다")
	void doesNotCreateDraftWhenBodyIsSentToBodylessCreation() throws Exception {
		assertError(call(post("/api/v1/accommodations", "{\"hostId\":2}")), 400, "C001");
		assertError(call(post("/api/v1/accommodations", "{\"name\":\"우리 집\"}")), 400, "C001");

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accommodation", Integer.class)).isEqualTo(1);
	}

	@Test
	@DisplayName("최근 본 숙소 목록 조회에 본문을 보내 거절되면 게시 중단한 숙소의 기록을 정리하지 않는다")
	void keepsHistoryWhenRecentlyViewedReadHasBody() throws Exception {
		redis.opsForZSet().add(HISTORY_KEY, String.valueOf(ACCOMMODATION), 1_000L);
		jdbc.update("UPDATE accommodation SET status = 'UNPUBLISHED' WHERE id = ?", ACCOMMODATION);

		MockHttpServletResponse rejected = call(get("/api/v1/members/recently-viewed")
			.contentType(MediaType.APPLICATION_JSON).content("{}"));
		jdbc.update("UPDATE accommodation SET status = 'PUBLISHED' WHERE id = ?", ACCOMMODATION);
		MockHttpServletResponse read = call(get("/api/v1/members/recently-viewed"));

		assertError(rejected, 400, "C001");
		assertThat(read.getStatus()).isEqualTo(200);
		assertThat(body(read).at("/data/accommodations/0/accommodation_id").asLong()).isEqualTo(ACCOMMODATION);
	}

	@Test
	@DisplayName("본문 없는 위시리스트 삭제·최근 본 숙소 기록에 본문을 보내면 400(C001)이고 목록·기록을 바꾸지 않는다")
	void keepsDataWhenBodyIsSentToBodylessMutation() throws Exception {
		assertError(call(MockMvcRequestBuilders.request(HttpMethod.DELETE, URI.create("/api/v1/members/wishlists/"
			+ WISHLIST)).contentType(MediaType.TEXT_PLAIN).content("x")), 400, "C001");
		assertError(call(post("/api/v1/members/recently-viewed/" + ACCOMMODATION, "{\"memberId\":2}")), 400, "C001");

		assertThat(jdbc.queryForObject("SELECT status FROM wishlist WHERE id = ?", String.class, WISHLIST))
			.isEqualTo("ACTIVE");
		assertThat(redis.opsForZSet().size(HISTORY_KEY)).isZero();
	}

	private MockHttpServletResponse call(MockHttpServletRequestBuilder request) throws Exception {
		UserContext.set(new UserInfo(MEMBER));
		try {
			return mvc.perform(request).andReturn().getResponse();
		} finally {
			UserContext.clear();
		}
	}

	private static MockHttpServletRequestBuilder get(String uri) {
		return MockMvcRequestBuilders.request(HttpMethod.GET, URI.create(uri));
	}

	private static MockHttpServletRequestBuilder post(String uri, String json) {
		MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(HttpMethod.POST, URI.create(uri));
		return json == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(json);
	}

	private static MockHttpServletRequestBuilder patch(String uri, String json) {
		return MockMvcRequestBuilders.request(HttpMethod.PATCH, URI.create(uri))
			.contentType(MediaType.APPLICATION_JSON).content(json);
	}

	private void assertError(MockHttpServletResponse response, int status, String code) throws Exception {
		assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
		assertThat(body(response).at("/error/code").asString()).isEqualTo(code);
	}

	private JsonNode body(MockHttpServletResponse response) throws Exception {
		return jsonMapper.readTree(response.getContentAsString());
	}
}
