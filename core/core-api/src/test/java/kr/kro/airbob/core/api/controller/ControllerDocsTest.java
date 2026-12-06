package kr.kro.airbob.core.api.controller;

import static org.hamcrest.Matchers.is;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.restdocs.cookies.CookieDocumentation.cookieWithName;
import static org.springframework.restdocs.cookies.CookieDocumentation.requestCookies;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.responseFields;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.restdocs.AutoConfigureRestDocs;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.restdocs.cookies.RequestCookiesSnippet;
import org.springframework.restdocs.payload.FieldDescriptor;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.restdocs.payload.ResponseFieldsSnippet;
import org.springframework.restdocs.request.ParameterDescriptor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.test.api.DocumentedErrors;
import kr.kro.airbob.test.api.RestDocsTest;
import kr.kro.airbob.test.api.RestDocsUtils;

/**
 * 컨트롤러 문서 테스트의 기반
 * 실제 컨트롤러와 웹 계층에 서비스 목({@link MockedServices})을 붙인 컨텍스트 하나를 모든 하위 클래스가 공유
 * 그래서 하위 클래스에는 {@code @MockitoBean}·{@code @Import}·{@code @TestPropertySource} 추가 금지
 * (추가 시 컨텍스트가 하나 더 생겨 테스트 지연)
 * 서비스 목은 {@code @Autowired}로 주입
 * 응답 값 단언은 {@code jsonPath(...).value(is(...))}처럼 Matcher로 작성
 * 리터럴을 넘기는 {@code value(true)}·{@code value(10)}은 {@code [true]}·{@code "10"}처럼 JSON 타입이 바뀐 값도 통과
 * 소수 필드는 {@code isNumber()} 확인 뒤 {@code value(comparesEqualTo(...), BigDecimal.class)}로 값만 비교
 * {@code is(0)}은 같은 값인 {@code 0.00}을 거부
 */
@SpringBootTest(classes = ControllerTestApplication.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@AutoConfigureRestDocs(uriScheme = "https", uriHost = "api.airbob.cloud", uriPort = 443)
@MockedServices
public abstract class ControllerDocsTest extends RestDocsTest {

	/**
	 * {@link #SESSION} 쿠키가 가리키는 회원
	 */
	protected static final long MEMBER_ID = 10L;
	protected static final Cookie SESSION = new Cookie("SESSION_ID", "documentation-session");
	/**
	 * 모든 커서 API의 기본·최대 페이지 크기
	 * {@link #cursorParameters()} 설명의 근거, 공통 오류 검사가 핸들러 설정과 같은지 확인
	 */
	protected static final int CURSOR_DEFAULT_SIZE = 20;
	protected static final int CURSOR_MAX_SIZE = 50;

	@Autowired
	protected MockMvc mockMvc;

	@MockitoBean
	private RedisTemplate<String, Object> redis;

	@Autowired
	private MemberService memberService;

	@BeforeEach
	void signIn() {
		ValueOperations<String, Object> values = mock(ValueOperations.class);
		given(redis.opsForValue()).willReturn(values);
		given(values.get("SESSION:documentation-session")).willReturn(MEMBER_ID);
		given(redis.hasKey("MEMBER_SESSION_ACTIVE:" + MEMBER_ID)).willReturn(true);
	}

	/**
	 * {@link #SESSION} 회원을 활성 ADMIN으로 만드는 준비, 관리자 API 테스트의 {@code @BeforeEach}에서 호출
	 */
	protected void signInAsAdmin() {
		given(memberService.isActiveAdmin(MEMBER_ID)).willReturn(true);
	}

	/**
	 * 로그인이 필요한 API의 세션 쿠키 설명
	 */
	protected static RequestCookiesSnippet sessionCookie() {
		return requestCookies(cookieWithName("SESSION_ID").description("로그인 응답으로 받은 세션 ID"));
	}

	/**
	 * 성공 응답 봉투의 {@code result}와 {@code data} 아래 필드
	 * 늘 null인 {@code error}는 표에서 제외(템플릿 문서 테스트와 같은 방식)
	 * {@code data} 아래 필드는 {@code data.} 없이 기술
	 * null이 될 수 있는 필드는 {@code optional()}과 {@code type()}으로 표시, 문서 표의 "null 가능" 열
	 * {@code optional()}은 키가 빠진 응답도 통과시키므로 어느 테스트에서든 null 값을 {@code value(nullValue())}로 단언해 키 존재 확인
	 * 키 자체가 생략되는 필드에는 {@code optional()} 미사용
	 */
	protected static ResponseFieldsSnippet successResponse(FieldDescriptor... data) {
		return successEnvelope().andWithPrefix("data.", data);
	}

	/**
	 * {@code data}가 배열인 성공 응답
	 * 원소 필드는 {@code data[].} 없이 기술, 예시 응답의 배열은 비어 있지 않아야 함
	 */
	protected static ResponseFieldsSnippet successListResponse(FieldDescriptor... item) {
		return successEnvelope().andWithPrefix("data[].", item);
	}

	/**
	 * 응답할 값이 없어 {@code data}가 null인 성공 응답
	 */
	protected static ResponseFieldsSnippet emptySuccessResponse() {
		return successEnvelope()
			.and(fieldWithPath("data").optional().type(JsonFieldType.NULL).description("응답할 값이 없어 항상 null"));
	}

	private static ResponseFieldsSnippet successEnvelope() {
		return responseFields(
			fieldWithPath("result").description("처리 결과. 항상 SUCCESS"),
			fieldWithPath("error").type(JsonFieldType.NULL).ignored());
	}

	/**
	 * 커서 페이지 요청의 {@code cursor}와 {@code size}
	 */
	protected static ParameterDescriptor[] cursorParameters() {
		return new ParameterDescriptor[] {
			parameterWithName("cursor").optional()
				.description("이전 응답의 page_info.next_cursor 값. 첫 페이지는 생략, 조회 조건을 바꾸면 처음부터"),
			parameterWithName("size").optional()
				.description("한 페이지의 최대 항목 수. 1~" + CURSOR_MAX_SIZE + ", 기본 " + CURSOR_DEFAULT_SIZE)};
	}

	/**
	 * 커서 페이지 응답의 {@code page_info}
	 * {@link #successResponse}처럼 {@code data.}를 붙여 사용
	 */
	protected static FieldDescriptor[] pageInfoFields() {
		return new FieldDescriptor[] {
			fieldWithPath("page_info.has_next").description("다음 페이지 존재 여부"),
			fieldWithPath("page_info.next_cursor").optional().type(JsonFieldType.STRING)
				.description("다음 요청의 cursor 값. 마지막 페이지에서는 null"),
			fieldWithPath("page_info.current_size").description("이번 응답의 항목 수")};
	}

	/**
	 * 응답의 상태, 실패 표시, 오류 코드를 단언한 뒤에만 그 요청을 처리한 operation의 오류 표에 기록
	 * 이 기록이 증명하는 범위는 "서비스가 이 예외를 던지면 이 상태와 코드로 응답"까지
	 */
	protected void documentError(ResultActions actions, ErrorType errorType, String situation) throws Exception {
		MvcResult result = actions
			.andExpect(status().is(errorType.getStatus().value()))
			.andExpect(jsonPath("$.result").value(is("ERROR")))
			.andExpect(jsonPath("$.error.code").value(is(errorType.getCode().name())))
			.andReturn();
		DocumentedErrors.record(RestDocsUtils.toSnippetId(result.getHandler()), errorType.getCode().name(),
			errorType.getStatus().value(), errorType.getMessage(), situation);
	}
}
