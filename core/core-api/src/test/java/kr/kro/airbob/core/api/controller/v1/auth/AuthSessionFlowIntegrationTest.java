package kr.kro.airbob.core.api.controller.v1.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mindrot.jbcrypt.BCrypt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import co.elastic.clients.elasticsearch.ElasticsearchAsyncClient;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.elasticsearch.core.search.TotalHitsRelation;
import io.awspring.cloud.s3.S3Template;
import jakarta.servlet.http.Cookie;
import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.domain.member.MemberStatus;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.domain.search.AccommodationDocument;
import kr.kro.airbob.core.domain.search.AccommodationDocumentReader;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import tools.jackson.databind.json.JsonMapper;

// 실제 세션 필터·Redis·MySQL을 거치는 로그인 세션 흐름과 세션 저장소 장애·지연
// 보호 경로의 세션 저장소 오류는 필터 밖으로 던져 서블릿 컨테이너의 /error가 응답하므로 그 경우만 내장 서버로 요청
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false", webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@MockElasticsearchAndS3
@DisplayName("로그인 세션 흐름과 세션 저장소 장애 통합")
class AuthSessionFlowIntegrationTest extends ContainerContextTest {

	private static final String PASSWORD = "example-password";
	private static final long HOST = 900L;
	private static final String HOST_EMAIL = "flow-host@example.invalid";
	private static final long ACCOMMODATION = 930L;

	private final String id = UUID.randomUUID().toString().substring(0, 8);
	private final String emailA = "flow-a-" + id + "@example.invalid";
	private final String emailB = "flow-b-" + id + "@example.invalid";
	private long memberA;
	private long memberB;

	@Autowired
	private MockMvc mvc;
	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private JsonMapper mapper;
	@Autowired
	private StringRedisTemplate redis;
	@MockitoSpyBean
	private SessionRedisRepository sessions;
	@MockitoSpyBean
	private MemberRepository memberRepository;
	@Autowired
	private S3Template s3Template;
	@Autowired
	@Qualifier(AccommodationDocumentReader.SEARCH_CLIENT)
	private ElasticsearchAsyncClient searchClient;

	@BeforeEach
	void setUp() {
		memberA = insertMember(emailA);
		memberB = insertMember(emailB);
		if (jdbc.queryForObject("SELECT COUNT(*) FROM accommodation WHERE id = ?", Long.class, ACCOMMODATION) == 0) {
			insertPublishedAccommodation();
		}
		// 회원 A가 찜한 숙소라 A의 세션으로 본 상세는 익명 응답과 다름
		jdbc.update("""
			INSERT INTO wishlist (name, member_id, status, created_at, updated_at)
			VALUES ('흐름 찜', ?, 'ACTIVE', NOW(6), NOW(6))
			""", memberA);
		jdbc.update("""
			INSERT INTO wishlist_accommodation (wishlist_id, accommodation_id, created_at, updated_at)
			SELECT id, ?, NOW(6), NOW(6) FROM wishlist WHERE member_id = ?
			""", ACCOMMODATION, memberA);
	}

	@Test
	@DisplayName("다른 회원의 세션이나 임의 값을 싣고 로그인하면 새 세션은 실린 값과 다르고, 실린 세션은 401(M004)이 된다")
	void replacesPresentedSessionOnLogin() throws Exception {
		Cookie previous = sessionOf(memberA);
		Cookie random = new Cookie("SESSION_ID", "random-" + id);

		MockHttpServletResponse overPrevious = login(emailB, PASSWORD, previous);
		MockHttpServletResponse overRandom = login(emailB, PASSWORD, random);

		Cookie fromPrevious = overPrevious.getCookie("SESSION_ID");
		assertThat(fromPrevious.getValue()).isNotEqualTo(previous.getValue());
		assertThat(overRandom.getCookie("SESSION_ID").getValue()).isNotEqualTo(random.getValue());
		assertThat(memberIdOf(me(fromPrevious))).isEqualTo(memberB);
		assertRejected(me(previous), 401, "M004");
	}

	@Test
	@DisplayName("같은 회원의 로그인 둘이 동시에 오면 둘 다 200이고 서로 다른 유효한 세션 둘이 생긴다")
	void createsTwoSessionsForConcurrentLogins() throws Exception {
		List<MockHttpServletResponse> responses;
		try (var executor = Executors.newFixedThreadPool(2)) {
			var first = executor.submit(() -> login(emailA, PASSWORD, null));
			var second = executor.submit(() -> login(emailA, PASSWORD, null));
			responses = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
		}

		assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(200, 200);
		Cookie first = responses.getFirst().getCookie("SESSION_ID");
		Cookie second = responses.getLast().getCookie("SESSION_ID");
		assertThat(first.getValue()).isNotEqualTo(second.getValue());
		assertThat(memberIdOf(me(first))).isEqualTo(memberA);
		assertThat(memberIdOf(me(second))).isEqualTo(memberA);
	}

	@Test
	@DisplayName("세션을 싣고 보낸 로그인이 401·400으로 실패하면 Set-Cookie가 없고 실린 세션은 그대로 그 회원이다")
	void keepsPresentedSessionOnFailedLogin() throws Exception {
		Cookie previous = sessionOf(memberA);

		MockHttpServletResponse wrongPassword = login(emailB, "wrong-password", previous);
		MockHttpServletResponse brokenJson = mvc.perform(post("/api/v1/auth/login").cookie(previous)
			.contentType(MediaType.APPLICATION_JSON).content("{\"email\":")).andReturn().getResponse();

		assertRejected(wrongPassword, 401, "M003");
		assertRejected(brokenJson, 400, "C001");
		assertThat(wrongPassword.getHeader("Set-Cookie")).isNull();
		assertThat(brokenJson.getHeader("Set-Cookie")).isNull();
		assertThat(memberIdOf(me(previous))).isEqualTo(memberA);
	}

	@Test
	@DisplayName("실패한 로그인, 가입, 쿠키 없는 공개 API, 무효 쿠키 로그아웃은 Set-Cookie가 없고 세션 수를 바꾸지 않는다")
	void createsNoSessionWithoutLogin() throws Exception {
		long before = sessionCount();

		List<MockHttpServletResponse> responses = List.of(
			mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andReturn().getResponse(),
			login(emailA, "wrong-password", null),
			mvc.perform(post("/api/v1/members").contentType(MediaType.APPLICATION_JSON)
				.content(mapper.createObjectNode()
					.put("email", "flow-new-" + id + "@example.invalid").put("password", PASSWORD)
					.put("nickname", "새 회원")
					.toString()))
				.andReturn().getResponse(),
			mvc.perform(get(detailPath())).andReturn().getResponse(),
			mvc.perform(post("/api/v1/auth/logout").cookie(new Cookie("SESSION_ID", "random-" + id)))
				.andReturn().getResponse());

		assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactly(400, 401, 201, 200, 401);
		assertThat(responses).allSatisfy(response -> assertThat(response.getHeader("Set-Cookie")).isNull());
		assertThat(sessionCount()).isEqualTo(before);
	}

	@Test
	@DisplayName("로그아웃한 세션으로 숙소 상세·리뷰 목록·로그인을 부르면 찜 여부가 보이지 않고 쿠키 없이 보낸 요청과 같은 응답이다")
	void treatsLoggedOutSessionAsAnonymous() throws Exception {
		Cookie loggedOut = sessionOf(memberA);
		assertWishlisted(loggedOut);
		mvc.perform(post("/api/v1/auth/logout").cookie(loggedOut));

		assertSameAsAnonymous(get(detailPath()), loggedOut);
		assertSameAsAnonymous(get(reviewsPath()), loggedOut);
		assertThat(login(emailA, PASSWORD, loggedOut).getStatus()).isEqualTo(200);
	}

	@Test
	@DisplayName("세션 저장소가 2초보다 늦으면 로그인과 로그인 회원 조회는 지연이 끝나기 전에 500(C003)으로 답한다")
	void failsWithinTimeoutOnSlowSessionStore() throws Exception {
		Cookie session = sessionOf(memberA);
		try {
			pauseRedis(Duration.ofSeconds(6));
			long started = System.nanoTime();
			MockHttpServletResponse loggedIn = login(emailA, PASSWORD, null);
			HttpResponse<String> me = overHttp("GET", "/api/v1/auth/me", session);
			Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

			assertRejected(loggedIn, 500, "C003");
			assertRejected(me, 500, "C003");
			assertThat(loggedIn.getHeader("Set-Cookie")).isNull();
			assertThat(elapsed).isLessThan(Duration.ofSeconds(6));
		} finally {
			await().atMost(Duration.ofSeconds(10)).ignoreExceptions()
				.until(() -> "PONG".equals(redis.execute(RedisConnection::ping)));
		}
	}

	@Test
	@DisplayName("세션 저장소에 연결하지 못하면 유효한 쿠키의 로그인 회원 조회·로그아웃·최근 본 숙소 기록·조회·삭제와 숙소 주인의 PNG 업로드는 500(C003)이고 기록과 파일을 바꾸지 않으며, 쿠키 없는 조회는 401(M004)이다")
	void failsProtectedPathsOnSessionStoreFailure() throws Exception {
		Cookie session = sessionOf(memberA);
		Cookie hostSession = sessionOf(HOST);
		String recentlyViewedKey = "recently_viewed_v2:" + memberA;
		redis.opsForZSet().add(recentlyViewedKey, "%019d".formatted(ACCOMMODATION), 1D);
		willThrow(new RedisConnectionFailureException("session store down")).given(sessions).touch(anyString());

		assertRejected(overHttp("GET", "/api/v1/auth/me", session), 500, "C003");
		assertRejected(overHttp("POST", "/api/v1/auth/logout", session), 500, "C003");
		assertRejected(overHttp("POST", recentlyViewedPath(), session), 500, "C003");
		assertRejected(overHttp("GET", "/api/v1/members/recently-viewed", session), 500, "C003");
		assertRejected(overHttp("DELETE", recentlyViewedPath(), session), 500, "C003");
		assertThat(redis.opsForZSet().rangeWithScores(recentlyViewedKey, 0, -1))
			.extracting(ZSetOperations.TypedTuple::getScore).containsExactly(1D);
		assertRejected(uploadImageOverHttp(hostSession), 500, "C003");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accommodation_image WHERE accommodation_id = ?",
			Long.class, ACCOMMODATION)).isZero();
		then(s3Template).shouldHaveNoInteractions();
		assertRejected(mvc.perform(get("/api/v1/auth/me")).andReturn().getResponse(), 401, "M004");
	}

	@Test
	@DisplayName("세션 저장소에 저장하지 못하면 맞는 비밀번호의 로그인도 500(C003)이고 Set-Cookie가 없다")
	void failsLoginOnSessionStoreFailure() throws Exception {
		willThrow(new RedisConnectionFailureException("session store down")).given(sessions)
			.save(anyString(), anyLong());

		MockHttpServletResponse response = login(emailA, PASSWORD, null);

		assertRejected(response, 500, "C003");
		assertThat(response.getHeader("Set-Cookie")).isNull();
	}

	@Test
	@DisplayName("세션 저장소에 연결하지 못해도 유효한 쿠키의 숙소 상세·리뷰 목록은 찜 여부 없이 비로그인과 같은 200이다")
	void servesPublicPathsAsAnonymousOnSessionStoreFailure() throws Exception {
		Cookie session = sessionOf(memberA);
		assertWishlisted(session);
		willThrow(new RedisConnectionFailureException("session store down")).given(sessions).touch(anyString());

		assertSameAsAnonymous(get(detailPath()), session);
		assertSameAsAnonymous(get(reviewsPath()), session);
	}

	@Test
	@DisplayName("세션 저장소에 연결하지 못해도 유효한 쿠키의 숙소 검색은 찜 여부 없이 비로그인과 같은 200이다")
	void servesSearchAsAnonymousOnSessionStoreFailure() throws Exception {
		Cookie session = sessionOf(memberA);
		given(searchClient.search(any(SearchRequest.class), eq(AccommodationDocument.class)))
			.willReturn(CompletableFuture.completedFuture(searchHitOfAccommodation()));
		MockHttpServletResponse loggedIn = mvc.perform(searchRequest().cookie(session)).andReturn().getResponse();
		assertThat(mapper.readTree(loggedIn.getContentAsString())
			.at("/data/stay_search_result_listing/0/is_in_wishlist").asBoolean()).isTrue();
		willThrow(new RedisConnectionFailureException("session store down")).given(sessions).touch(anyString());

		assertSameAsAnonymous(searchRequest(), session);
	}

	@ParameterizedTest
	@ValueSource(strings = {"http://localhost:3000", "http://127.0.0.1:3000", "https://www.airbob.cloud",
		"https://airbob.cloud"})
	@DisplayName("허용 출처의 로그인 사전 요청과 실제 요청은 그 출처와 자격 증명 허용 헤더를 받는다")
	void allowsCredentialedCorsForAllowedOrigins(String origin) throws Exception {
		MockHttpServletResponse preflight = preflight(origin);
		MockHttpServletResponse actual = loginFrom(origin);

		for (MockHttpServletResponse response : List.of(preflight, actual)) {
			assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isEqualTo(origin);
			assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)).isEqualTo("true");
		}
		assertThat(actual.getStatus()).isEqualTo(200);
	}

	@Test
	@DisplayName("누구나 배포할 수 있는 출처의 로그인 사전 요청과 실제 요청에는 출처·자격 증명 허용 헤더가 없다")
	void withholdsCorsFromDeployableOrigin() throws Exception {
		String origin = "https://x.vercel.app";

		for (MockHttpServletResponse response : List.of(preflight(origin), loginFrom(origin))) {
			assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
			assertThat(response.getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)).isNull();
			assertThat(response.getHeader("Set-Cookie")).isNull();
		}
	}

	@Test
	@DisplayName("MySQL의 회원 조회가 실패하면 로그인 회원 조회와 관리자 역할 변경은 500(C003)이고 역할과 이력은 그대로다")
	void keepsRoleAndHistoryOnMemberLookupFailure() throws Exception {
		Cookie adminSession = sessionOf(insertAdmin());
		willThrow(new DataAccessResourceFailureException("database down")).given(memberRepository)
			.findProfileByIdAndStatus(anyLong(), any(MemberStatus.class));
		willThrow(new DataAccessResourceFailureException("database down")).given(memberRepository)
			.findAllByIdForUpdate(any());

		assertRejected(me(adminSession), 500, "C003");
		assertRejected(changeRole(adminSession, memberA, "ADMIN"), 500, "C003");

		assertThat(jdbc.queryForObject("SELECT role FROM member WHERE id = ?", String.class, memberA))
			.isEqualTo("MEMBER");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member_history WHERE member_id = ?", Long.class,
			memberA)).isZero();
	}

	@Test
	@DisplayName("호스트의 로그인·로그아웃·역할 변경은 캐시된 숙소 상세를 바꾸지 않고 아웃박스에 아무것도 남기지 않는다")
	void leavesAccommodationCacheAndOutboxOnAuthChanges() throws Exception {
		Cookie adminSession = sessionOf(insertAdmin());
		assertThat(mvc.perform(get(detailPath())).andReturn().getResponse().getStatus()).isEqualTo(200);
		String cacheKey = "airbob:cache:accommodation-detail:v1:{" + ACCOMMODATION + "}";
		String cached = redis.opsForValue().get(cacheKey);
		long outbox = jdbc.queryForObject("SELECT COUNT(*) FROM outbox", Long.class);

		Cookie hostSession = login(HOST_EMAIL, PASSWORD, null).getCookie("SESSION_ID");
		assertThat(mvc.perform(post("/api/v1/auth/logout").cookie(hostSession)).andReturn().getResponse()
			.getStatus()).isEqualTo(200);
		assertThat(changeRole(adminSession, HOST, "ADMIN").getStatus()).isEqualTo(200);
		assertThat(changeRole(adminSession, HOST, "MEMBER").getStatus()).isEqualTo(200);

		assertThat(cached).isNotNull();
		assertThat(redis.opsForValue().get(cacheKey)).isEqualTo(cached);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox", Long.class)).isEqualTo(outbox);
	}

	private MockHttpServletResponse preflight(String origin) throws Exception {
		return mvc.perform(options("/api/v1/auth/login").header(HttpHeaders.ORIGIN, origin)
			.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
			.header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type")).andReturn().getResponse();
	}

	private MockHttpServletResponse loginFrom(String origin) throws Exception {
		return mvc.perform(post("/api/v1/auth/login").header(HttpHeaders.ORIGIN, origin)
			.contentType(MediaType.APPLICATION_JSON)
			.content(mapper.createObjectNode().put("email", emailA).put("password", PASSWORD).toString()))
			.andReturn().getResponse();
	}

	private MockHttpServletResponse changeRole(Cookie session, long targetId, String role) throws Exception {
		return mvc.perform(patch("/api/v1/admin/members/{memberId}/role", targetId).cookie(session)
			.contentType(MediaType.APPLICATION_JSON)
			.content(mapper.createObjectNode().put("role", role).put("reason", "흐름 확인").toString()))
			.andReturn().getResponse();
	}

	private long insertAdmin() {
		long admin = insertMember("flow-admin-" + id + "@example.invalid");
		jdbc.update("UPDATE member SET role = 'ADMIN' WHERE id = ?", admin);
		return admin;
	}

	private void assertWishlisted(Cookie cookie) throws Exception {
		MockHttpServletResponse response = mvc.perform(get(detailPath()).cookie(cookie)).andReturn().getResponse();

		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(mapper.readTree(response.getContentAsString()).at("/data/is_in_wishlist").asBoolean()).isTrue();
	}

	private void assertSameAsAnonymous(MockHttpServletRequestBuilder request, Cookie cookie) throws Exception {
		MockHttpServletResponse anonymous = mvc.perform(request).andReturn().getResponse();
		MockHttpServletResponse withCookie = mvc.perform(request.cookie(cookie)).andReturn().getResponse();

		assertThat(withCookie.getStatus()).isEqualTo(200);
		assertThat(anonymous.getStatus()).isEqualTo(200);
		assertThat(mapper.readTree(withCookie.getContentAsString()))
			.isEqualTo(mapper.readTree(anonymous.getContentAsString()));
	}

	private void assertRejected(MockHttpServletResponse response, int status, String code) throws Exception {
		assertThat(response.getStatus()).isEqualTo(status);
		assertThat(mapper.readTree(response.getContentAsString()).at("/error/code").asString()).isEqualTo(code);
	}

	private void assertRejected(HttpResponse<String> response, int status, String code) {
		assertThat(response.statusCode()).isEqualTo(status);
		assertThat(mapper.readTree(response.body()).at("/error/code").asString()).isEqualTo(code);
	}

	private HttpResponse<String> overHttp(String method, String path, Cookie cookie) throws Exception {
		try (HttpClient client = HttpClient.newHttpClient()) {
			return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.header(HttpHeaders.COOKIE, "SESSION_ID=" + cookie.getValue())
				.method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
		}
	}

	/** 정상 세션이면 저장되는 PNG 서명 파일 하나의 숙소 이미지 업로드 */
	private HttpResponse<String> uploadImageOverHttp(Cookie cookie) throws Exception {
		String boundary = "session-flow-boundary";
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		body.writeBytes(("--" + boundary + "\r\n"
			+ "Content-Disposition: form-data; name=\"images\"; filename=\"room.png\"\r\n"
			+ "Content-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
		body.writeBytes(new byte[] {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1});
		body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
		try (HttpClient client = HttpClient.newHttpClient()) {
			return client.send(HttpRequest.newBuilder(
				URI.create("http://localhost:" + port + "/api/v1/accommodations/" + ACCOMMODATION + "/images"))
				.header(HttpHeaders.COOKIE, "SESSION_ID=" + cookie.getValue())
				.header(HttpHeaders.CONTENT_TYPE, "multipart/form-data; boundary=" + boundary)
				.POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(),
				HttpResponse.BodyHandlers.ofString());
		}
	}

	// 일반 Redis의 모든 명령을 잠시 멈춤(세션 저장소 응답 지연), 멈춤은 정해진 시간 뒤 저절로 풀림
	private void pauseRedis(Duration duration) {
		redis.execute((RedisCallback<Object>)connection -> connection.execute("CLIENT", "PAUSE".getBytes(),
			String.valueOf(duration.toMillis()).getBytes(), "ALL".getBytes()));
	}

	private MockHttpServletResponse login(String email, String password, Cookie cookie) throws Exception {
		var request = post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content(mapper.createObjectNode().put("email", email).put("password", password).toString());
		if (cookie != null) {
			request.cookie(cookie);
		}
		return mvc.perform(request).andReturn().getResponse();
	}

	private MockHttpServletResponse me(Cookie cookie) throws Exception {
		return mvc.perform(get("/api/v1/auth/me").cookie(cookie)).andReturn().getResponse();
	}

	private long memberIdOf(MockHttpServletResponse response) throws Exception {
		assertThat(response.getStatus()).isEqualTo(200);
		return mapper.readTree(response.getContentAsString()).at("/data/id").asLong();
	}

	private Cookie sessionOf(long memberId) {
		String sessionId = "flow-" + memberId + "-" + UUID.randomUUID();
		sessions.save(sessionId, memberId);
		return new Cookie("SESSION_ID", sessionId);
	}

	private long sessionCount() {
		return redis.keys("AUTH_SESSION:*").size();
	}

	private static String detailPath() {
		return "/api/v1/accommodations/" + ACCOMMODATION;
	}

	private static String recentlyViewedPath() {
		return "/api/v1/members/recently-viewed/" + ACCOMMODATION;
	}

	private static MockHttpServletRequestBuilder searchRequest() {
		return get("/api/v1/search/accommodations").param("destination", "흐름");
	}

	// 회원 A가 찜한 숙소 하나가 맞는 검색 결과
	private static SearchResponse<AccommodationDocument> searchHitOfAccommodation() {
		AccommodationDocument document = AccommodationDocument.builder()
			.accommodationId(ACCOMMODATION)
			.name("흐름 숙소")
			.basePrice(100_000L)
			.currency("KRW")
			.type("ENTIRE_PLACE")
			.build();
		return SearchResponse.of(response -> response.took(1).timedOut(false)
			.shards(shards -> shards.total(1).successful(1).failed(0))
			.hits(hits -> hits.total(total -> total.value(1).relation(TotalHitsRelation.Eq))
				.hits(Hit.of(hit -> hit.index("accommodations").id("flow").source(document)))));
	}

	private static String reviewsPath() {
		return "/api/v1/accommodations/" + ACCOMMODATION + "/reviews";
	}

	private long insertMember(String email) {
		jdbc.update("""
			INSERT INTO member (email, password, nickname, role, status, created_at, updated_at)
			VALUES (?, ?, '흐름 회원', 'MEMBER', 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
			""", email, BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4)));
		return jdbc.queryForObject("SELECT id FROM member WHERE email = ?", Long.class, email);
	}

	private void insertPublishedAccommodation() {
		jdbc.update("""
			INSERT INTO member (id, email, password, nickname, role, status, created_at, updated_at)
			VALUES (?, ?, ?, '흐름 호스트', 'MEMBER', 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
			""", HOST, HOST_EMAIL, BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4)));
		jdbc.update("""
			INSERT INTO address (id, country, state, city, district, street, detail, postal_code, latitude, longitude,
				updated_at)
			VALUES (940, '대한민국', '서울특별시', '서울', '마포구', '흐름 도로', NULL, '04000', 37.55, 126.92, NOW(6))
			""");
		jdbc.update("""
			INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, updated_at)
			VALUES (950, 4, 1, 0, NOW(6))
			""");
		jdbc.update("""
			INSERT INTO accommodation (id, member_id, accommodation_uid, name, description, type, base_price, currency,
				address_id, occupancy_policy_id, status, check_in_time, check_out_time, time_zone_id, updated_at,
				created_at)
			VALUES (?, ?, UUID_TO_BIN(UUID()), '흐름 숙소', '세션 흐름 확인용 숙소', 'APARTMENT', 150000, 'KRW', 940, 950,
				'PUBLISHED', '15:00:00', '11:00:00', 'Asia/Seoul', NOW(6), NOW(6))
			""", ACCOMMODATION, HOST);
	}
}
