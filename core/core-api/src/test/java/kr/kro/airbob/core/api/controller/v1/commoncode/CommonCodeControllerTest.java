package kr.kro.airbob.core.api.controller.v1.commoncode;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.is;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.commoncode.CommonCodeDetail;
import kr.kro.airbob.core.domain.commoncode.CommonCodeService;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("공통 코드 API")
class CommonCodeControllerTest extends ControllerDocsTest {

	private static final String CODES = "/api/v1/common-codes/{group}";

	@Autowired
	private CommonCodeService commonCodeService;

	@Nested
	@DisplayName("활성 공통 코드 조회")
	class GetCommonCodesTest {

		@Test
		@DisplayName("그룹을 대문자로 바꿔 조회하고 활성 코드의 코드·이름·정렬 순서만 응답한다")
		void returnsActiveCodesOfGroup() throws Exception {
			given(commonCodeService.getCodes("AMENITY_TYPE")).willReturn(List.of(
				new CommonCodeDetail("WIFI", "무선 인터넷", "숙소 전체 무선 인터넷", -1, true),
				new CommonCodeDetail("PARKING", "주차", null, 2, true)));

			mockMvc.perform(get(CODES, "amenity_type"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data[0].code").value(is("WIFI")))
				.andExpect(jsonPath("$.data[0].sort_order").value(is(-1)))
				.andExpect(jsonPath("$.data[0].description").doesNotExist())
				.andExpect(jsonPath("$.data[0].active").doesNotExist())
				.andDo(documentHandler(
					pathParameters(parameterWithName("group").description(
						"조회할 그룹 코드. 대문자로 바꾼 뒤 글자가 정확히 같은 것만 찾음(앞뒤 공백·악센트·전각이 다르면 없는 값). `AMENITY_TYPE`(편의시설), `ACCOMMODATION_TYPE`(숙소 유형) 또는 관리자가 등록한 그룹")),
					successListResponse(
						fieldWithPath("code").description("그룹 내 고유 코드. 숙소 유형·편의시설 입력에는 표시명이 아닌 이 값을 사용"),
						fieldWithPath("name").description("화면에 표시할 이름"),
						fieldWithPath("sort_order")
							.description("정렬 값. 오름차순, 같으면 code의 글자 코드 순서(숫자 → 대문자 → 밑줄), 음수 가능"))));
		}

		@Test
		@DisplayName("활성 그룹에 활성 코드가 없으면 빈 배열로 응답하고 만료된 세션 쿠키가 있어도 조회된다")
		void returnsEmptyListEvenWithExpiredSession() throws Exception {
			given(commonCodeService.getCodes("EMPTY_GROUP")).willReturn(List.of());

			mockMvc.perform(get(CODES, "empty_group").cookie(new Cookie("SESSION_ID", "expired-session")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data").isArray())
				.andExpect(jsonPath("$.data").isEmpty());
		}

		@Test
		@DisplayName("없거나 비활성인 그룹이면 빈 배열이 아니라 404(CC001)로 응답한다")
		void rejectsMissingGroup() throws Exception {
			willThrow(new CoreException(ErrorType.COMMON_CODE_GROUP_NOT_FOUND)).given(commonCodeService)
				.getCodes("MISSING_GROUP");

			documentError(mockMvc.perform(get(CODES, "missing_group")), ErrorType.COMMON_CODE_GROUP_NOT_FOUND,
				"그룹이 없거나 비활성");
		}
	}
}
