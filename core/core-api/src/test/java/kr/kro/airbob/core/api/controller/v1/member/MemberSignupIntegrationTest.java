package kr.kro.airbob.core.api.controller.v1.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mindrot.jbcrypt.BCrypt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberStatus;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

// 실제 필터·JSON 변환기·검증기·MySQL을 거치는 가입과 이메일 로그인
// 클래스 안의 테스트가 같은 DB를 쓰므로 테스트마다 새 이메일
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@MockElasticsearchAndS3
@DisplayName("회원 가입과 이메일 로그인 통합")
class MemberSignupIntegrationTest extends ContainerContextTest {

	private static final String PASSWORD = "example-password";
	private static final String STORED_IMAGE = "https://images.airbob.test/profile/original.jpg";
	private static final String OTHER_DUPLICATE_TRIGGER = "member_signup_other_duplicate";

	private final String id = UUID.randomUUID().toString().substring(0, 8);
	private final String email = "signup-" + id + "@example.invalid";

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

	@AfterEach
	void dropTrigger() {
		jdbc.execute("DROP TRIGGER IF EXISTS " + OTHER_DUPLICATE_TRIGGER);
	}

	@Test
	@DisplayName("가입은 활성 일반 회원과 생성 이력 한 행을 남기고 세션을 발급하지 않는다")
	void signupCommitsActiveOrdinaryMemberAndHistoryWithoutLoggingIn() throws Exception {
		MockHttpServletResponse response = signup(signupRequest().putNull("thumbnail_image_url"), null);

		assertThat(response.getStatus()).isEqualTo(201);
		assertThat(mapper.readTree(response.getContentAsString()))
			.isEqualTo(mapper.readTree("{\"result\":\"SUCCESS\",\"data\":null,\"error\":null}"));
		assertThat(response.getHeader("Set-Cookie")).isNull();
		Map<String, Object> member = memberRow(email);
		assertThat(member).containsEntry("role", "MEMBER").containsEntry("status", "ACTIVE")
			.containsEntry("thumbnail_image_url", null).containsEntry("created_by", null);
		assertThat(BCrypt.checkpw(PASSWORD, (String)member.get("password"))).isTrue();
		assertThat(jdbc.queryForList("""
			SELECT change_type, status, history_created_by FROM member_history WHERE member_id = ?
			""", member.get("id"))).singleElement().satisfies(history -> assertThat(history)
			.containsEntry("change_type", "CREATE").containsEntry("status", "ACTIVE")
			.containsEntry("history_created_by", null));
	}

	@ParameterizedTest
	@ValueSource(strings = {"role", "status", "thumbnailImageUrl"})
	@DisplayName("등록되지 않은 필드(역할·상태, 카멜 표기 이름)를 실으면 400(C001)과 그 키로 거절하고 회원을 만들지 않는다")
	void rejectsUnknownFieldsWithoutCreatingMember(String key) throws Exception {
		MockHttpServletResponse response = signup(signupRequest().put(key, "ADMIN"), null);

		assertThat(response.getStatus()).isEqualTo(400);
		assertThat(mapper.readTree(response.getContentAsString()).at("/error/code").asString()).isEqualTo("C001");
		assertThat(mapper.readTree(response.getContentAsString()).at("/error/data/0/field").asString()).isEqualTo(key);
		assertThat(memberCount(email)).isZero();
	}

	@ParameterizedTest
	@EnumSource(MemberStatus.class)
	@DisplayName("이미 등록된 이메일로 가입하면 409(M002)이고 기존 회원의 닉네임·이미지·비밀번호·역할과 이력은 그대로이며 응답에 보낸 비밀번호·이메일이 없다")
	void keepsExistingMemberOnDuplicateEmail(MemberStatus status) throws Exception {
		long memberId = insertMember(email, PASSWORD, status);
		Map<String, Object> before = memberRow(email);

		MockHttpServletResponse response = signup(signupRequest().put("password", "new-password-1")
			.put("nickname", "새 닉네임").put("thumbnail_image_url", "https://images.airbob.test/profile/new.jpg"), null);

		assertThat(response.getStatus()).isEqualTo(409);
		assertThat(mapper.readTree(response.getContentAsString()).at("/error/code").asString()).isEqualTo("M002");
		assertThat(response.getContentAsString()).doesNotContain("new-password-1", email);
		assertThat(memberRow(email)).isEqualTo(before);
		assertThat(memberCount(email)).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member_history WHERE member_id = ?", Long.class,
			memberId)).isZero();
	}

	@Test
	@DisplayName("가입 409·400과 로그인 401은 기존 회원의 비밀번호를 바꾸지 않아 기존 비밀번호로만 로그인되고, 어느 응답에도 보낸 비밀번호·이메일이 없다")
	void keepsOriginalPasswordOnFailedSignups() throws Exception {
		insertMember(email, PASSWORD, MemberStatus.ACTIVE);

		MockHttpServletResponse conflict = signup(signupRequest().put("password", "new-password-1"), null);
		MockHttpServletResponse tooLong = signup(signupRequest().put("password", "p".repeat(21)), null);
		MockHttpServletResponse wrong = login(email, "new-password-1", null);

		assertThat(List.of(conflict.getStatus(), tooLong.getStatus(), wrong.getStatus())).containsExactly(409, 400,
			401);
		for (MockHttpServletResponse response : List.of(conflict, tooLong, wrong)) {
			assertThat(response.getContentAsString()).doesNotContain("new-password-1", "p".repeat(21), email);
		}
		assertThat(login(email, PASSWORD, null).getStatus()).isEqualTo(200);
	}

	@Test
	@DisplayName("이메일은 대소문자와 전각·반각 같은 글자 모양 차이를 무시해, 그것만 다른 주소는 가입이 409(M002)이고 같은 회원으로 로그인된다")
	void ignoresEmailCaseAndWidth() throws Exception {
		String registered = "Case1-" + id + "@Example.Invalid";
		String fullWidth = "Case\uFF11-" + id + "@Example.Invalid";
		insertMember(registered, PASSWORD, MemberStatus.ACTIVE);

		MockHttpServletResponse duplicated = signup(signupRequest().put("email", registered.toLowerCase()), null);
		MockHttpServletResponse widthDuplicated = signup(signupRequest().put("email", fullWidth), null);
		MockHttpServletResponse loggedIn = login(registered.toUpperCase(), PASSWORD, null);
		MockHttpServletResponse widthLoggedIn = login(fullWidth, PASSWORD, null);

		assertThat(duplicated.getStatus()).isEqualTo(409);
		assertThat(widthDuplicated.getStatus()).isEqualTo(409);
		assertThat(loggedIn.getStatus()).isEqualTo(200);
		assertThat(widthLoggedIn.getStatus()).isEqualTo(200);
		assertThat(memberCount(registered)).isEqualTo(1);
	}

	@ParameterizedTest
	@ValueSource(strings = {"josé:jose", "straße:strasse"})
	@DisplayName("악센트나 ß만 다른 이메일은 다른 주소라 가입은 201이고, 그 주소로는 기존 회원으로 로그인되지 않는다(401 M003)")
	void distinguishesEmailAccents(String pair) throws Exception {
		String registered = pair.split(":")[0] + "-" + id + "@example.invalid";
		String other = pair.split(":")[1] + "-" + id + "@example.invalid";
		insertMember(registered, PASSWORD, MemberStatus.ACTIVE);

		MockHttpServletResponse loggedIn = login(other, PASSWORD, null);
		MockHttpServletResponse created = signup(signupRequest().put("email", other), null);

		assertThat(loggedIn.getStatus()).isEqualTo(401);
		assertThat(mapper.readTree(loggedIn.getContentAsString()).at("/error/code").asString()).isEqualTo("M003");
		assertThat(created.getStatus()).isEqualTo(201);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member WHERE email IN (?, ?)", Long.class, registered,
			other)).isEqualTo(2);
	}

	@Test
	@DisplayName("닉네임과 비밀번호의 앞뒤 공백은 지우지 않아, 공백을 포함한 비밀번호로만 로그인되고 닉네임도 그대로 보인다")
	void keepsSurroundingSpacesOfNicknameAndPassword() throws Exception {
		assertThat(signup(signupRequest().put("nickname", " 여행자 ").put("password", " password1 "), null)
			.getStatus()).isEqualTo(201);

		MockHttpServletResponse withSpaces = login(email, " password1 ", null);
		MockHttpServletResponse withoutSpaces = login(email, "password1", null);

		assertThat(withSpaces.getStatus()).isEqualTo(200);
		assertThat(withoutSpaces.getStatus()).isEqualTo(401);
		assertThat(mapper.readTree(withoutSpaces.getContentAsString()).at("/error/code").asString()).isEqualTo("M003");
		MockHttpServletResponse me = mvc.perform(get("/api/v1/auth/me").cookie(sessionCookie(withSpaces)))
			.andReturn().getResponse();
		assertThat(mapper.readTree(me.getContentAsString()).at("/data/nickname").asString()).isEqualTo(" 여행자 ");
	}

	@ParameterizedTest
	@EnumSource(value = MemberStatus.class, names = {"DELETED", "DORMANT"})
	@DisplayName("탈퇴·휴면 회원은 맞는 비밀번호와 틀린 비밀번호 모두 401(M003)이고 세션을 받지 않는다")
	void rejectsLoginOfInactiveMembers(MemberStatus status) throws Exception {
		insertMember(email, PASSWORD, status);

		for (String password : List.of(PASSWORD, "wrong-password")) {
			MockHttpServletResponse response = login(email, password, null);
			assertThat(response.getStatus()).isEqualTo(401);
			assertThat(mapper.readTree(response.getContentAsString()).at("/error/code").asString()).isEqualTo("M003");
			assertThat(response.getHeader("Set-Cookie")).isNull();
		}
	}

	@Test
	@DisplayName("관리자 세션을 싣고 가입해도 새 회원은 생성자 없는 활성 일반 회원이고 세션은 발급·교체되지 않는다")
	void keepsRequesterSessionOnSignupWithSession() throws Exception {
		long adminId = insertMember("admin-" + id + "@example.invalid", PASSWORD, MemberStatus.ACTIVE);
		jdbc.update("UPDATE member SET role = 'ADMIN' WHERE id = ?", adminId);
		Cookie adminSession = new Cookie("SESSION_ID", "signup-admin-" + id);
		sessions.save(adminSession.getValue(), adminId);

		MockHttpServletResponse response = signup(signupRequest(), adminSession);

		assertThat(response.getStatus()).isEqualTo(201);
		assertThat(response.getHeader("Set-Cookie")).isNull();
		assertThat(memberRow(email)).containsEntry("role", "MEMBER").containsEntry("status", "ACTIVE")
			.containsEntry("created_by", null);
		MockHttpServletResponse me = mvc.perform(get("/api/v1/auth/me").cookie(adminSession)).andReturn().getResponse();
		assertThat(mapper.readTree(me.getContentAsString()).at("/data/id").asLong()).isEqualTo(adminId);
	}

	@Test
	@DisplayName("무효 세션 쿠키를 실은 가입과 로그인은 쿠키 없이 보낸 요청과 같게 201과 200이다")
	void ignoresInvalidCookieOnPublicRequests() throws Exception {
		Cookie invalid = new Cookie("SESSION_ID", "random-" + id);

		MockHttpServletResponse signedUp = signup(signupRequest(), invalid);
		MockHttpServletResponse loggedIn = login(email, PASSWORD, invalid);

		assertThat(signedUp.getStatus()).isEqualTo(201);
		assertThat(signedUp.getHeader("Set-Cookie")).isNull();
		assertThat(loggedIn.getStatus()).isEqualTo(200);
		assertThat(sessionCookie(loggedIn).getValue()).isNotEqualTo(invalid.getValue());
	}

	@Test
	@DisplayName("같은 이메일로 동시에 가입하면 하나는 201, 다른 하나는 409(M002)이고 회원과 이력은 한 건씩이다")
	void concurrentSignupReturnsOneCreatedAndOneConflictWithoutPartialHistory() throws Exception {
		CyclicBarrier beforeInsert = new CyclicBarrier(2);
		var repositoryDelegate = mockingDetails(memberRepository).getMockCreationSettings().getDefaultAnswer();
		willAnswer(call -> {
			beforeInsert.await(10, TimeUnit.SECONDS);
			// Spring Data 인터페이스 스파이가 실제 Repository 프록시에 위임
			return repositoryDelegate.answer(call);
		}).given(memberRepository).save(any(Member.class));

		List<MockHttpServletResponse> responses;
		try (var executor = Executors.newFixedThreadPool(2)) {
			var first = executor.submit(() -> signup(signupRequest(), null));
			var second = executor.submit(() -> signup(signupRequest(), null));
			responses = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
		}
		// 간헐 실패 시 두 응답의 상태와 본문을 실패 메시지 첫 줄에 남김
		String outcome = describe(responses);
		assertThat(responses).as(outcome).extracting(MockHttpServletResponse::getStatus)
			.containsExactlyInAnyOrder(201, 409);
		for (MockHttpServletResponse response : responses) {
			if (response.getStatus() == 409) {
				assertThat(mapper.readTree(response.getContentAsString()).at("/error/code").asString()).as(outcome)
					.isEqualTo("M002");
			}
		}
		assertThat(memberCount(email)).isEqualTo(1);
		assertThat(jdbc.queryForObject("""
			SELECT COUNT(*) FROM member_history h JOIN member m ON m.id = h.member_id WHERE m.email = ?
			""", Long.class, email)).isEqualTo(1);
	}

	@Test
	@DisplayName("이메일이 아닌 다른 키의 중복으로 저장이 실패하면 이메일 중복(409)이 아니라 500(C003)이고 회원을 남기지 않는다")
	void returnsServerErrorForOtherDuplicateKey() throws Exception {
		jdbc.execute("CREATE TRIGGER " + OTHER_DUPLICATE_TRIGGER + " BEFORE INSERT ON member FOR EACH ROW "
			+ "SIGNAL SQLSTATE '23000' SET MYSQL_ERRNO = 1062, "
			+ "MESSAGE_TEXT = 'Duplicate entry ''x'' for key ''member.uk_member_other'''");

		MockHttpServletResponse response = signup(signupRequest(), null);

		assertThat(response.getStatus()).isEqualTo(500);
		assertThat(mapper.readTree(response.getContentAsString()).at("/error/code").asString()).isEqualTo("C003");
		assertThat(memberCount(email)).isZero();
	}

	@Test
	@DisplayName("저장소 한도를 넘는 썸네일 주소는 400(C001)이고 회원을 만들지 않는다")
	void thumbnailBeyondStorageLimitReturnsBadRequestWithoutCreatingMember() throws Exception {
		MockHttpServletResponse response = signup(signupRequest().put("thumbnail_image_url",
			"https://images.airbob.test/" + "a".repeat(256)), null);

		assertThat(response.getStatus()).isEqualTo(400);
		assertThat(mapper.readTree(response.getContentAsString()).at("/error/code").asString()).isEqualTo("C001");
		assertThat(memberCount(email)).isZero();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	@DisplayName("가입·로그인이 성공, 400, 401, 5xx로 끝나도 로그에 보낸 비밀번호가 없다")
	void omitsPasswordsFromLogs(CapturedOutput output) throws Exception {
		String created = "created-" + id;
		String tooLong = "too-long-password-" + id;
		String wrong = "wrong-password-" + id;
		String failed = "failed-password-" + id;

		assertThat(signup(signupRequest().put("password", created), null).getStatus()).isEqualTo(201);
		assertThat(signup(signupRequest().put("password", tooLong), null).getStatus()).isEqualTo(400);
		assertThat(login(email, wrong, null).getStatus()).isEqualTo(401);
		willThrow(new DataAccessResourceFailureException("database down")).given(memberRepository)
			.findByEmailAndStatus(anyString(), any());
		assertThat(login(email, failed, null).getStatus()).isEqualTo(500);

		assertThat(output.getAll()).doesNotContain(created, tooLong, wrong, failed);
	}

	private ObjectNode signupRequest() {
		return mapper.createObjectNode().put("email", email).put("password", PASSWORD).put("nickname", "여행자");
	}

	private MockHttpServletResponse signup(ObjectNode body, Cookie cookie) throws Exception {
		var request = post("/api/v1/members").contentType(MediaType.APPLICATION_JSON).content(body.toString());
		if (cookie != null) {
			request.cookie(cookie);
		}
		return mvc.perform(request).andReturn().getResponse();
	}

	private MockHttpServletResponse login(String loginEmail, String password, Cookie cookie) throws Exception {
		var request = post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content(mapper.createObjectNode().put("email", loginEmail).put("password", password).toString());
		if (cookie != null) {
			request.cookie(cookie);
		}
		return mvc.perform(request).andReturn().getResponse();
	}

	private static Cookie sessionCookie(MockHttpServletResponse response) {
		return response.getCookie("SESSION_ID");
	}

	private long insertMember(String memberEmail, String password, MemberStatus status) {
		jdbc.update("""
			INSERT INTO member (email, password, nickname, role, status, thumbnail_image_url, created_at, updated_at)
			VALUES (?, ?, '기존 회원', 'MEMBER', ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
			""", memberEmail, BCrypt.hashpw(password, BCrypt.gensalt(4)), status.name(), STORED_IMAGE);
		return jdbc.queryForObject("SELECT id FROM member WHERE email = ?", Long.class, memberEmail);
	}

	private Map<String, Object> memberRow(String memberEmail) {
		return jdbc.queryForMap("""
			SELECT id, email, password, nickname, role, status, thumbnail_image_url, created_by
			FROM member WHERE email = ?
			""", memberEmail);
	}

	private long memberCount(String memberEmail) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM member WHERE email = ?", Long.class, memberEmail);
	}

	private static String describe(List<MockHttpServletResponse> responses) throws Exception {
		StringBuilder outcome = new StringBuilder();
		for (MockHttpServletResponse response : responses) {
			outcome.append(response.getStatus()).append(' ').append(response.getContentAsString()).append("; ");
		}
		return outcome.toString();
	}
}
