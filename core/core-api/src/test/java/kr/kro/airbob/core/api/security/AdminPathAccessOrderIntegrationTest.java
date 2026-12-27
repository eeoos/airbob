package kr.kro.airbob.core.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willThrow;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@MockElasticsearchAndS3
@DisplayName("관리자 경로의 역할 검사 순서 HTTP 계약")
class AdminPathAccessOrderIntegrationTest extends ContainerContextTest {

	private static final long MEMBER = 10L;
	private static final long ADMIN = 40L;

	@Autowired
	private WebApplicationContext context;
	@Autowired
	private JsonMapper jsonMapper;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private AdminAuthFilter adminAuthFilter;
	@MockitoSpyBean
	private MemberService memberService;
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		// 실제 서블릿 순서처럼 관리자 필터를 MVC 앞에 둠(세션 필터 대신 UserContext로 요청 회원을 정함)
		mvc = MockMvcBuilders.webAppContextSetup(context).addFilter(adminAuthFilter, "/api/v1/admin/*").build();
		jdbc.update("DELETE FROM member");
		jdbc.update(
			"""
				INSERT INTO member (id, nickname, status, role, updated_at, email, password, created_at)
				VALUES (?, '회원', 'ACTIVE', 'MEMBER', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', NOW(6)), (?, '관리자', 'ACTIVE', 'ADMIN', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', NOW(6))
				""",
			MEMBER, ADMIN);
	}

	@AfterEach
	void clearUser() {
		UserContext.clear();
	}

	@ParameterizedTest
	@ValueSource(strings = {"GET:/api/v1/admin/coupon-issuance/rebuild", "DELETE:/api/v1/admin/members/1/role",
		"PUT:/api/v1/admin/payment-operations/manual-review"})
	@DisplayName("관리자가 아닌 회원은 관리자 경로에 지원하지 않는 메서드로 요청해도 405 대신 403(M006)을 받는다")
	void rejectsMemberBeforeMethodCheck(String target) throws Exception {
		MockHttpServletResponse response = call(MEMBER, target);

		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(jsonMapper.readTree(response.getContentAsString()).at("/error/code").asString()).isEqualTo("M006");
		assertThat(response.getHeader("Allow")).isNull();
	}

	@ParameterizedTest
	@ValueSource(strings = {"GET:/api/v1/admin/coupon-issuance/rebuild", "DELETE:/api/v1/admin/members/1/role"})
	@DisplayName("관리자는 관리자 경로의 지원하지 않는 메서드에 405(C002)와 Allow 헤더를 받는다")
	void tellsAdminAboutUnsupportedMethod(String target) throws Exception {
		MockHttpServletResponse response = call(ADMIN, target);

		assertThat(response.getStatus()).isEqualTo(405);
		assertThat(jsonMapper.readTree(response.getContentAsString()).at("/error/code").asString()).isEqualTo("C002");
		assertThat(response.getHeader("Allow")).isNotNull();
	}

	@Test
	@DisplayName("역할 조회가 DB 장애로 실패하면 다른 API와 같은 500(C003) 공통 응답을 준다")
	void answersRoleLookupFailureWithCommonErrorResponse() throws Exception {
		willThrow(new DataAccessResourceFailureException("database down")).given(memberService).getActiveRole(MEMBER);

		MockHttpServletResponse response = call(MEMBER, "GET:/api/v1/admin/common-code-groups");

		assertThat(response.getStatus()).isEqualTo(500);
		assertThat(jsonMapper.readTree(response.getContentAsString()))
			.isEqualTo(jsonMapper.readTree("""
				{"result":"ERROR","data":null,"error":{"code":"C003","message":"%s","data":null}}
				""".formatted(ErrorType.INTERNAL_SERVER_ERROR.getMessage())));
	}

	private MockHttpServletResponse call(long memberId, String target) throws Exception {
		String[] parts = target.split(":", 2);
		UserContext.set(new UserInfo(memberId));
		try {
			return mvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(parts[0]), parts[1]))
				.andReturn().getResponse();
		} finally {
			UserContext.clear();
		}
	}
}
