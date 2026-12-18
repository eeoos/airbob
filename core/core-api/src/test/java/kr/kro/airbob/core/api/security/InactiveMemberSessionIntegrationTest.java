package kr.kro.airbob.core.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.domain.member.MemberStatus;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import tools.jackson.databind.json.JsonMapper;

// 세션은 남았는데 회원이 활성이 아니게 된 경우(운영 DB로 상태를 바꾸고 세션 무효화를 빠뜨림)
// 실제 세션 필터·관리자 필터·서비스·MySQL을 거쳐, 회원 상태를 MySQL로 읽는 API가 401/M004로 거절하고 아무것도 만들지 않는지 확인
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@MockElasticsearchAndS3
@DisplayName("활성이 아닌 회원의 남은 세션")
class InactiveMemberSessionIntegrationTest extends ContainerContextTest {

	private static final long MEMBER = 10L;
	private static final Cookie SESSION = new Cookie("SESSION_ID", "inactive-member-session");
	private static final List<String> CREATED_TABLES = List.of("wishlist", "review", "accommodation",
		"reservation_quote", "reservation_checkout_request", "reservation", "member_history");

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private JsonMapper mapper;
	@Autowired
	private SessionRedisRepository sessions;
	@MockitoSpyBean
	private MemberRepository memberRepository;

	@BeforeEach
	void setUp() {
		for (String table : CREATED_TABLES) {
			jdbc.update("DELETE FROM " + table);
		}
		jdbc.update("DELETE FROM member");
		jdbc.update(
			"""
				INSERT INTO member (id, email, nickname, status, role, created_at, updated_at, password)
				VALUES (?, 'inactive-session@example.invalid', '남은 세션 회원', 'ACTIVE', 'ADMIN', NOW(6), NOW(6), 'synthetic-password-hash')
				""",
			MEMBER);
		sessions.save(SESSION.getValue(), MEMBER);
	}

	static Stream<Arguments> requestsReadingMemberStatus() {
		LocalDate checkIn = LocalDate.now(ZoneOffset.UTC).plusDays(30);
		String quote = """
			{"accommodation_id":1,"check_in_date":"%s","check_out_date":"%s","guest_count":2}
			""".formatted(checkIn, checkIn.plusDays(2));
		List<Api> apis = List.of(
			new Api("로그인 회원 조회", () -> get("/api/v1/auth/me")),
			new Api("위시리스트 생성", () -> json(post("/api/v1/members/wishlists"), "{\"name\":\"서울 여행\"}")),
			new Api("리뷰 작성", () -> json(post("/api/v1/accommodations/1/reviews"),
				"{\"rating\":5,\"content\":\"좋았어요\"}")),
			new Api("숙소 생성", () -> post("/api/v1/accommodations")),
			new Api("예약 견적", () -> json(post("/api/v1/reservation-quotes"), quote)),
			new Api("예약 체크아웃", () -> json(
				post("/api/v1/reservations").header("Idempotency-Key", "inactive-member-checkout"),
				"{\"quote_uid\":\"" + UUID.randomUUID() + "\"}")),
			new Api("관리자 API", () -> get("/api/v1/admin/common-code-groups")));
		return Stream.of(MemberStatus.DELETED, MemberStatus.DORMANT)
			.flatMap(status -> apis.stream().map(api -> Arguments.of(status, api)));
	}

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("requestsReadingMemberStatus")
	@DisplayName("회원 상태를 MySQL로 읽는 API와 관리자 API는 회원이 활성이 아니면 401(M004)로 답하고 아무것도 만들지 않는다")
	void rejectsRemainingSessionOfInactiveMember(MemberStatus status, Api api) throws Exception {
		// 같은 세션이 활성일 때는 인증되므로, 아래 401은 세션이 아니라 회원 상태 때문
		assertThat(mvc.perform(get("/api/v1/auth/me").cookie(SESSION)).andReturn().getResponse().getStatus())
			.isEqualTo(200);
		jdbc.update("UPDATE member SET status = ? WHERE id = ?", status.name(), MEMBER);

		MockHttpServletResponse response = mvc.perform(api.request().get().cookie(SESSION))
			.andReturn().getResponse();

		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(errorCode(response)).isEqualTo("M004");
		for (String table : CREATED_TABLES) {
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class)).as(table).isZero();
		}
	}

	@Test
	@DisplayName("세션은 확인됐는데 로그인 회원 조회에서 회원 상태를 MySQL에서 읽지 못하면 500(C003)이다")
	void answersMemberLookupFailureWithServerError() throws Exception {
		willThrow(new DataAccessResourceFailureException("database down")).given(memberRepository)
			.findProfileByIdAndStatus(MEMBER, MemberStatus.ACTIVE);

		MockHttpServletResponse response = mvc.perform(get("/api/v1/auth/me").cookie(SESSION))
			.andReturn().getResponse();

		assertThat(response.getStatus()).isEqualTo(500);
		assertThat(errorCode(response)).isEqualTo("C003");
	}

	private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
		return request.contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private String errorCode(MockHttpServletResponse response) throws Exception {
		return mapper.readTree(response.getContentAsString()).at("/error/code").asString();
	}

	private record Api(String name, Supplier<MockHttpServletRequestBuilder> request) {

		@Override
		public String toString() {
			return name;
		}
	}
}
