package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.api.config.RequestBodyJsonHttpMessageConverter;
import kr.kro.airbob.core.api.controller.ApiControllerAdvice;
import kr.kro.airbob.core.domain.coupon.CouponCampaignChanger;
import kr.kro.airbob.core.domain.coupon.CouponCampaignSynchronizer;
import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.coupon.CouponService;
import kr.kro.airbob.core.domain.coupon.CouponStockPreparationService;
import kr.kro.airbob.core.domain.coupon.CouponWriter;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionReader;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.PromotionFixture;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@ContainerDataJpaTest
@ActiveProfiles("test")
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class, CouponService.class,
	CouponStockPreparationService.class, CouponCampaignChanger.class, CouponCampaignSynchronizer.class,
	CouponReader.class, CouponWriter.class, PromotionReader.class,
	CouponAdministrationIntegrationTest.CouponRedisTestConfiguration.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CouponAdministrationIntegrationTest {

	@TestConfiguration(proxyBeanMethods = false)
	static class CouponRedisTestConfiguration {

		@Bean
		CouponRedisFixture couponRedis() {
			return new CouponRedisFixture(CouponRedisContainer.shared());
		}

		@Bean
		CouponIssuanceStore couponIssuanceStore(CouponRedisFixture couponRedis) {
			return couponRedis.openStore();
		}
	}

	@Autowired
	CouponService service;
	@Autowired
	CouponStockPreparationService preparation;
	@Autowired
	CouponRedisFixture couponRedis;
	@Autowired
	JdbcTemplate jdbc;
	private final JsonMapper mapper = JsonMapper.builderWithJackson2Defaults()
		.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
		.disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
	private MockMvc mvc;
	private LocalDateTime start;

	@BeforeEach
	void setUp() {
		couponRedis.clear();
		couponRedis.markReady();
		jdbc.update("DELETE FROM member_coupon");
		jdbc.update("DELETE FROM coupon");
		// 한국 시간 낮 12시라 UTC 날짜와 이벤트 날짜가 같음
		start = databaseNow().toLocalDate().plusDays(2).atTime(3, 0, 0, 123456000);
		// 운영과 같은 순서: JSON 본문 읽기는 엄격 변환기, 응답 쓰기는 공유 매퍼 변환기
		mvc = MockMvcBuilders.standaloneSetup(new CouponAdminController(service, preparation))
			.setControllerAdvice(new ApiControllerAdvice())
			.setMessageConverters(RequestBodyJsonHttpMessageConverter.from(mapper),
				new JacksonJsonHttpMessageConverter(mapper))
			.build();
	}

	@ParameterizedTest
	@ValueSource(strings = {"name", "description"})
	@DisplayName("수정에 보낸 이름·설명이 255자를 넘으면 병합 전에 400(C001)과 그 필드이고 준비된 재고와 설정은 그대로다")
	void rejectsOversizedPatchAndKeepsPreparedStockAndMetadata(String field) throws Exception {
		long id = create();
		preparation.prepare(id);
		update(id, mapper.createObjectNode().put(field, "😀".repeat(128)).put("total_quantity", 5))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("C001"))
			.andExpect(jsonPath("$.error.data[0].field").value(field));
		assertThat(jdbc.queryForMap("SELECT name,description,total_quantity FROM coupon WHERE id = ?", id))
			.containsEntry("name", "쿠폰").containsEntry("description", "안내").containsEntry("total_quantity", 2);
		assertThat(preparedQuantity(id)).isEqualTo("2");
	}

	// 다섯 자리 이상 연도(+10000-01-01T00:00:00Z 등)는 시각 표기가 아니라 본문 읽기에서 400(C004)
	@ParameterizedTest
	@ValueSource(strings = {"0999-12-31T23:59:59Z", "9999-12-31T23:59:59.999999500Z"})
	@DisplayName("MySQL이 저장할 수 있는 범위를 벗어난 사용 기간은 400(CP013)이고 바뀌지 않는다")
	void rejectsDatesOutsideMysqlRangeBeforePersistence(String time) throws Exception {
		long id = create();

		assertInvalidUpdate(id, mapper.createObjectNode().put(time.startsWith("0999") ? "usable_from" : "usable_until",
			time));
	}

	@Test
	@DisplayName("마이크로초로 반올림하면 발급 시작과 종료가 같아지는 기간은 400(CP013)이고 바뀌지 않는다")
	void validatesIntervalsAtThePrecisionActuallyStoredInMysql() throws Exception {
		long id = create();

		assertInvalidUpdate(id, mapper.createObjectNode()
			.put("issue_start_at", start.plusNanos(100).toInstant(ZoneOffset.UTC).toString())
			.put("issue_end_at", start.plusNanos(200).toInstant(ZoneOffset.UTC).toString()));
	}

	@Test
	@DisplayName("UTF-16 코드 단위 255자 이름(이모지 127개와 한 글자)과 255자 설명을 저장하고 마이크로초 미만 시각은 반올림한다")
	void acceptsMaximumUnicodeTextAndRoundsSubMicrosecondInstants() throws Exception {
		long id = create();

		update(id, mapper.createObjectNode().put("name", "😀".repeat(127) + "가").put("description", "가".repeat(255))
			.put("issue_start_at", start.plusNanos(789).toInstant(ZoneOffset.UTC).toString()))
			.andExpect(status().isOk());

		assertThat(jdbc.queryForObject("SELECT CHAR_LENGTH(name) FROM coupon", Integer.class)).isEqualTo(128);
		assertThat(jdbc.queryForObject("SELECT issue_start_at FROM coupon", LocalDateTime.class))
			.isEqualTo(start.plusNanos(1000));
	}

	@Test
	@DisplayName("수정에 null로 보낸 값은 그대로 두고, 빈 설명은 저장한다")
	void patchNullsLeaveFieldsUnchanged() throws Exception {
		long id = create();
		preparation.prepare(id);

		update(id, mapper.createObjectNode().putNull("description").putNull("total_quantity")
			.putNull("max_discount_amount")).andExpect(status().isOk());

		assertThat(jdbc.queryForMap("SELECT description,max_discount_amount FROM coupon WHERE id = ?", id))
			.containsEntry("description", "안내").containsEntry("max_discount_amount", 5000);
		assertThat(preparedQuantity(id)).isEqualTo("2");
		update(id, mapper.createObjectNode().put("description", "")).andExpect(status().isOk());
		assertThat(jdbc.queryForObject("SELECT description FROM coupon", String.class)).isEmpty();
	}

	@Test
	@DisplayName("보낸 값이 필드 하나만 보고 판정하는 조건을 어기면 400(C001)과 그 필드이고 바뀌지 않는다")
	void rejectsInvalidFieldsWithFieldErrors() throws Exception {
		long id = create();
		Map<String, Object> before = row(id);
		for (ObjectNode request : List.of(mapper.createObjectNode().put("name", " "),
			mapper.createObjectNode().put("discount_value", 0), mapper.createObjectNode().put("min_payment_price", -1),
			mapper.createObjectNode().put("max_discount_amount", -1),
			mapper.createObjectNode().put("total_quantity", 0))) {
			update(id, request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("C001"))
				.andExpect(jsonPath("$.error.data.length()").value(1))
				.andExpect(jsonPath("$.error.data[0].field").value(request.propertyNames().iterator().next()));
		}
		assertThat(row(id)).isEqualTo(before);
	}

	@Test
	@DisplayName("필드 사이 조건(정률 100 초과, 기간 순서)을 어기면 400(CP013)이고 바뀌지 않는다")
	void rejectsInvalidFinalConfigurationWithDomainError() throws Exception {
		long id = create();
		for (ObjectNode request : List.of(
			mapper.createObjectNode().put("discount_type", "PERCENTAGE").put("discount_value", 101),
			mapper.createObjectNode().put("issue_end_at", start.toInstant(ZoneOffset.UTC).toString()),
			mapper.createObjectNode().put("usable_until", start.toInstant(ZoneOffset.UTC).toString()),
			mapper.createObjectNode().put("usable_until", start.plusHours(1).toInstant(ZoneOffset.UTC).toString()))) {
			assertInvalidUpdate(id, request);
		}
	}

	@Test
	@DisplayName("MySQL이 저장할 수 있는 첫 시각과 마지막 시각의 사용 기간을 잘리지 않게 저장한다")
	void storesSupportedDateBoundariesWithoutDatabaseTruncation() throws Exception {
		update(create(), mapper.createObjectNode().put("usable_from", "1000-01-01T00:00:00Z")
			.put("usable_until", "9999-12-31T23:59:59.999999Z")).andExpect(status().isOk());

		assertThat(jdbc.queryForObject("SELECT usable_from FROM coupon", LocalDateTime.class))
			.isEqualTo(LocalDateTime.parse("1000-01-01T00:00:00"));
		assertThat(jdbc.queryForObject("SELECT usable_until FROM coupon", LocalDateTime.class))
			.isEqualTo(LocalDateTime.parse("9999-12-31T23:59:59.999999"));
	}

	private LocalDateTime databaseNow() {
		return jdbc.queryForObject("SELECT UTC_TIMESTAMP(6)", LocalDateTime.class);
	}

	/** 쿠폰 Redis가 발급할 총수량 */
	private String preparedQuantity(long couponId) {
		return couponRedis.campaign(couponId).get("total");
	}

	/** 이틀 뒤 한국 시간 낮 12시부터 10시간 발급하고 30일 동안 쓰는 총수량 2의 활성 쿠폰 */
	private long create() {
		jdbc.update("""
			INSERT INTO coupon (promotion_id, event_date, name, description, discount_type, discount_value,
			max_discount_amount, is_active, total_quantity, issue_start_at, issue_end_at, usable_from, usable_until,
			created_at, updated_at)
			VALUES (?, ?, '쿠폰', '안내', 'FIXED_AMOUNT', 1000, 5000, true, 2, ?, ?, ?, ?, NOW(6), NOW(6))
			""", PromotionFixture.insert(jdbc), start.toLocalDate(), start, start.plusHours(10), start,
			start.plusDays(30));
		return jdbc.queryForObject("SELECT MAX(id) FROM coupon", Long.class);
	}

	private ResultActions update(long couponId, ObjectNode body) throws Exception {
		return mvc.perform(patch("/api/v1/admin/coupons/{id}", couponId).contentType(MediaType.APPLICATION_JSON)
			.content(body.toString()));
	}

	private void assertInvalidUpdate(long couponId, ObjectNode body) throws Exception {
		Map<String, Object> before = row(couponId);
		update(couponId, body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("CP013"));
		assertThat(row(couponId)).isEqualTo(before);
	}

	private Map<String, Object> row(long couponId) {
		return jdbc.queryForMap("SELECT * FROM coupon WHERE id = ?", couponId);
	}
}
