package kr.kro.airbob.core.api.controller;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.BDDMockito.then;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import kr.kro.airbob.core.support.monitoring.QueryCountMetricRecorder;

/**
 * bootJar가 static/docs에 넣는 API 문서의 제공 경로 확인
 * 실제 세션 필터·인터셉터·정적 리소스 설정을 쓰고, 문서는 테스트 리소스의 고정 HTML로 대신함
 */
@DisplayName("API 문서 페이지 테스트")
class ApiDocsPageTest extends ControllerDocsTest {

	@Autowired
	private QueryCountMetricRecorder queryCountMetricRecorder;

	@Test
	@DisplayName("API 문서는 세션 없이 HTML로 응답하고 쿼리 수를 기록하지 않는다")
	void servesDocsWithoutSession() throws Exception {
		mockMvc.perform(get("/docs/index.html"))
			.andExpect(status().isOk())
			.andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
			.andExpect(content().string(containsString("Airbob API")));

		then(queryCountMetricRecorder).shouldHaveNoInteractions();
	}
}
