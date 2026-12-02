package kr.kro.airbob.core.api.controller;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.restdocs.AutoConfigureRestDocs;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.support.error.ErrorCode;
import kr.kro.airbob.test.api.DocumentedErrors;
import kr.kro.airbob.test.api.RestDocsTest;
import kr.kro.airbob.test.api.RestDocsUtils;

/**
 * 컨트롤러 문서 테스트의 기반
 * 실제 컨트롤러와 웹 계층에 서비스 목({@link MockedServices})을 붙인 컨텍스트 하나를 모든 하위 클래스가 공유
 * 그래서 하위 클래스에는 {@code @MockitoBean}·{@code @Import}·{@code @TestPropertySource} 추가 금지
 * (추가 시 컨텍스트가 하나 더 생겨 테스트 지연)
 * 서비스 목은 {@code @Autowired}로 주입
 */
@SpringBootTest(classes = ControllerTestApplication.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc
@AutoConfigureRestDocs(outputDir = ControllerDocsTest.SNIPPETS_DIRECTORY)
@MockedServices
public abstract class ControllerDocsTest extends RestDocsTest {

	/**
	 * MockMvc 스니펫 출력 경로(테스트 작업 디렉터리인 저장소 루트 기준)
	 * Gradle restDocsTest의 {@code airbob.restdocs.snippets}와 같은 경로, {@link SnippetOutputDirectoryTest}가 일치 확인
	 */
	static final String SNIPPETS_DIRECTORY = "core/core-api/build/generated-snippets";

	/**
	 * {@link #SESSION} 쿠키가 가리키는 회원
	 */
	protected static final long MEMBER_ID = 10L;
	protected static final Cookie SESSION = new Cookie("SESSION_ID", "documentation-session");

	@Autowired
	protected MockMvc mockMvc;

	@MockitoBean
	private RedisTemplate<String, Object> redis;

	@BeforeEach
	void signIn() {
		ValueOperations<String, Object> values = mock(ValueOperations.class);
		given(redis.opsForValue()).willReturn(values);
		given(values.get("SESSION:documentation-session")).willReturn(MEMBER_ID);
		given(redis.hasKey("MEMBER_SESSION_ACTIVE:" + MEMBER_ID)).willReturn(true);
	}

	/**
	 * 응답의 상태, 실패 표시, 오류 코드를 단언한 뒤에만 그 요청을 처리한 operation의 오류 표에 기록
	 * 이 기록이 증명하는 범위는 "서비스가 이 예외를 던지면 이 상태와 코드로 응답"까지
	 */
	protected void documentError(ResultActions actions, ErrorCode errorCode, String situation) throws Exception {
		MvcResult result = actions
			.andExpect(status().is(errorCode.getStatus().value()))
			.andExpect(jsonPath("$.success").value(false))
			.andExpect(jsonPath("$.error.code").value(errorCode.getCode()))
			.andReturn();
		DocumentedErrors.record(RestDocsUtils.toSnippetId(result.getHandler()), errorCode.getCode(),
			errorCode.getStatus().value(), errorCode.getMessage(), situation);
	}
}
