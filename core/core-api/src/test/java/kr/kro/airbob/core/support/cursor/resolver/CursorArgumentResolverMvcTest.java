package kr.kro.airbob.core.support.cursor.resolver;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.LocalDateTime;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.controller.ApiControllerAdvice;
import kr.kro.airbob.core.api.input.ApiRouteCatalog;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.cursor.dto.CouponCampaignCursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.cursor.dto.ReviewCursorData;
import kr.kro.airbob.core.support.cursor.util.CursorDecoder;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("커서 요청 HTTP 계약 테스트")
class CursorArgumentResolverMvcTest {

	private MockMvc mockMvc;
	private CursorEncoder cursorEncoder;

	@BeforeEach
	void setUp() {
		JsonMapper objectMapper = JsonMapper.builderWithJackson2Defaults()
			.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
			.disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
		CursorDecoder cursorDecoder = new CursorDecoder(objectMapper);
		CursorParamArgumentResolver argumentResolver = new CursorParamArgumentResolver(cursorDecoder);
		ReviewCursorParamArgumentResolver reviewArgumentResolver = new ReviewCursorParamArgumentResolver(cursorDecoder);
		CouponCampaignCursorParamArgumentResolver campaignArgumentResolver = new CouponCampaignCursorParamArgumentResolver(
			cursorDecoder);
		cursorEncoder = new CursorEncoder(objectMapper);

		mockMvc = MockMvcBuilders.standaloneSetup(new CursorTestController())
			.setCustomArgumentResolvers(argumentResolver, reviewArgumentResolver, campaignArgumentResolver)
			.setMessageConverters(new JacksonJsonHttpMessageConverter(objectMapper))
			.setControllerAdvice(new ApiControllerAdvice(ApiRouteCatalog.from(Map.of())))
			.build();
	}

	@ParameterizedTest
	@CsvSource(value = {
		"/cursor, abc", "/cursor, 1.5", "/cursor, ''", "/cursor, 2147483648",
		"/review-cursor, abc", "/campaign-cursor, abc"
	})
	@DisplayName("정수가 아닌 페이지 크기는 400(C004)과 size 매개변수, 허용 범위를 담은 사유로 응답한다")
	void rejectsNonNumericPageSize(String path, String size) throws Exception {
		mockMvc.perform(get(path)
			.param("size", size)
			.accept(MediaType.APPLICATION_JSON))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"C004","message":"%s","data":[
				{"field":"size","reason":"1 이상 50 이하의 정수여야 합니다."}]}}
				""".formatted(ErrorType.INVALID_TYPE_VALUE.getMessage()), true));
	}

	@ParameterizedTest
	@ValueSource(strings = {"/cursor", "/review-cursor", "/campaign-cursor"})
	@DisplayName("손상된 커서는 400(C010)과 cursor 매개변수 한 항목으로 응답한다")
	void rejectsMalformedCursor(String path) throws Exception {
		mockMvc.perform(get(path)
			.param("cursor", "%%%")
			.accept(MediaType.APPLICATION_JSON))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"C010","message":"%s","data":[
				{"field":"cursor","reason":"이전 응답의 next_cursor 값이어야 합니다."}]}}
				""".formatted(ErrorType.CURSOR_DECODING_ERROR.getMessage()), true));
	}

	@ParameterizedTest
	@CsvSource({
		"/cursor, 0", "/cursor, 51", "/cursor, -1",
		"/review-cursor, 0", "/review-cursor, 51",
		"/campaign-cursor, 0", "/campaign-cursor, 51"
	})
	@DisplayName("허용 범위를 벗어난 페이지 크기는 400(C001)과 size 매개변수, 허용 범위를 담은 사유로 응답한다")
	void rejectsOutOfRangePageSize(String path, String size) throws Exception {
		mockMvc.perform(get(path)
			.param("size", size)
			.accept(MediaType.APPLICATION_JSON))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"C001","message":"%s","data":[
				{"field":"size","reason":"1 이상 50 이하여야 합니다."}]}}
				""".formatted(ErrorType.INVALID_INPUT_VALUE.getMessage()), true));
	}

	@ParameterizedTest
	@CsvSource({
		"/cursor, 1", "/cursor, 50",
		"/review-cursor, 1", "/review-cursor, 50",
		"/campaign-cursor, 1", "/campaign-cursor, 50"
	})
	@DisplayName("페이지 크기 경계값을 허용한다")
	void acceptsPageSizeBoundaries(String path, String size) throws Exception {
		mockMvc.perform(get(path)
			.param("size", size)
			.accept(MediaType.APPLICATION_JSON))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.size").value(Integer.parseInt(size)));
	}

	@ParameterizedTest
	@ValueSource(strings = {"/cursor", "/review-cursor", "/campaign-cursor"})
	@DisplayName("페이지 인자를 생략하면 크기 20의 첫 페이지로 변환한다")
	void defaultsToFirstPage(String path) throws Exception {
		mockMvc.perform(get(path)
			.accept(MediaType.APPLICATION_JSON))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.size").value(20))
			.andExpect(jsonPath("$.data.last_id").isEmpty());
	}

	@Test
	@DisplayName("일반 커서를 일반 요청 값으로 변환한다")
	void resolvesGenericCursorRequest() throws Exception {
		String cursor = cursorEncoder.encode(new CursorData(
			17L,
			LocalDateTime.of(2026, 8, 13, 12, 30)));

		mockMvc.perform(get("/cursor")
			.param("size", "7")
			.param("cursor", cursor)
			.accept(MediaType.APPLICATION_JSON))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.size").value(7))
			.andExpect(jsonPath("$.data.last_id").value(17))
			.andExpect(jsonPath("$.data.last_created_at").value("2026-08-13T12:30:00"));
	}

	@Test
	@DisplayName("리뷰 커서를 리뷰 요청 값으로 변환한다")
	void resolvesReviewCursorRequest() throws Exception {
		String cursor = cursorEncoder.encode(new ReviewCursorData(
			23L,
			LocalDateTime.of(2026, 8, 13, 14, 15),
			4));

		mockMvc.perform(get("/review-cursor")
			.param("size", "7")
			.param("cursor", cursor)
			.accept(MediaType.APPLICATION_JSON))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.size").value(7))
			.andExpect(jsonPath("$.data.last_id").value(23))
			.andExpect(jsonPath("$.data.last_rating").value(4));
	}

	@Test
	@DisplayName("캠페인 커서의 발급 시작 시각과 마이크로초를 요청 값으로 변환한다")
	void resolvesCampaignCursorRequest() throws Exception {
		String cursor = cursorEncoder.encode(new CouponCampaignCursorData(
			29L,
			LocalDateTime.of(2026, 8, 13, 15, 45, 0, 123456000)));

		mockMvc.perform(get("/campaign-cursor")
			.param("size", "7")
			.param("cursor", cursor)
			.accept(MediaType.APPLICATION_JSON))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.size").value(7))
			.andExpect(jsonPath("$.data.last_id").value(29))
			.andExpect(jsonPath("$.data.last_issue_start_at").value("2026-08-13T15:45:00.123456"));
	}

	@Test
	@DisplayName("캠페인 목록에서 일반 커서를 사용하면 400으로 응답한다")
	void rejectsGenericCursorForCampaignRequest() throws Exception {
		String cursor = cursorEncoder.encode(new CursorData(
			17L,
			LocalDateTime.of(2026, 8, 13, 12, 30)));

		mockMvc.perform(get("/campaign-cursor")
			.param("cursor", cursor)
			.accept(MediaType.APPLICATION_JSON))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value("C010"));
	}

	@Test
	@DisplayName("내 쿠폰에 사용하는 일반 커서 요청에서 캠페인 커서를 거부한다")
	void rejectsCampaignCursorForGenericRequest() throws Exception {
		String cursor = cursorEncoder.encode(new CouponCampaignCursorData(
			29L,
			LocalDateTime.of(2026, 8, 13, 15, 45)));

		mockMvc.perform(get("/cursor")
			.param("cursor", cursor)
			.accept(MediaType.APPLICATION_JSON))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value("C010"));
	}

	@RestController
	private static class CursorTestController {

		@GetMapping("/cursor")
		ApiResponse<CursorRequest.CursorPageRequest> find(
			@CursorParam
			CursorRequest.CursorPageRequest request) {
			return ApiResponse.success(request);
		}

		@GetMapping("/review-cursor")
		ApiResponse<CursorRequest.ReviewCursorPageRequest> getReviews(
			@CursorParam
			CursorRequest.ReviewCursorPageRequest request) {
			return ApiResponse.success(request);
		}

		@GetMapping("/campaign-cursor")
		ApiResponse<CursorRequest.CouponCampaignCursorPageRequest> findCampaigns(
			@CursorParam
			CursorRequest.CouponCampaignCursorPageRequest request) {
			return ApiResponse.success(request);
		}
	}
}
