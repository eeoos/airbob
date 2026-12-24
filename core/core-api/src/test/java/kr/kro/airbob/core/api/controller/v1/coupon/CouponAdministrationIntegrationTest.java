package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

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
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@ContainerDataJpaTest
@ActiveProfiles("test")
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class, CouponService.class,
	CouponStockPreparationService.class, CouponCampaignChanger.class, CouponCampaignSynchronizer.class,
	CouponReader.class, CouponWriter.class,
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
		start = databaseNow().plusDays(1).withNano(123456000);
		// 운영과 같은 순서: JSON 본문 읽기는 엄격 변환기, 응답 쓰기는 공유 매퍼 변환기
		mvc = MockMvcBuilders.standaloneSetup(new CouponAdminController(service, preparation))
			.setControllerAdvice(new ApiControllerAdvice())
			.setMessageConverters(RequestBodyJsonHttpMessageConverter.from(mapper),
				new JacksonJsonHttpMessageConverter(mapper))
			.build();
	}

	@Test
	void creationReturnsTheIdentityNeededToPrepareStock() throws Exception {
		String body = mvc
			.perform(post("/api/v1/admin/coupons").contentType(MediaType.APPLICATION_JSON).content(valid().toString()))
			.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		long id = mapper.readTree(body).at("/data/id").asLong();
		assertThat(id).isPositive();
		assertThat(jdbc.queryForObject("SELECT id FROM coupon", Long.class)).isEqualTo(id);
		assertThat(jdbc.queryForObject("SELECT stock_prepared_at FROM coupon WHERE id = ?", LocalDateTime.class, id))
			.isNull();
		mvc.perform(post("/api/v1/admin/coupons/{id}/stock/prepare", id)).andExpect(status().isOk());
		assertThat(preparedQuantity(id)).isEqualTo("2");
	}

	@ParameterizedTest
	@ValueSource(strings = {"name", "description"})
	@DisplayName("이름·설명이 UTF-16 코드 단위로 255자를 넘으면 생성은 400(C001)과 그 필드이고 행을 만들지 않는다")
	void rejectsOversizedTextOnCreationWithoutWritingRows(String field) throws Exception {
		for (String text : List.of("가".repeat(256), "😀".repeat(128))) {
			assertInvalidCreateField(valid().put(field, text), field);
		}
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM coupon", Long.class)).isZero();
	}

	@ParameterizedTest
	@ValueSource(strings = {"name", "description"})
	@DisplayName("수정에 보낸 이름·설명이 255자를 넘으면 병합 전에 400(C001)과 그 필드이고 준비된 재고와 설정은 그대로다")
	void rejectsOversizedPatchAndKeepsPreparedStockAndMetadata(String field) throws Exception {
		long id = create();
		preparation.prepare(id);
		ObjectNode patch = mapper.createObjectNode().put(field, "😀".repeat(128)).put("total_quantity", 5);
		mvc.perform(
			patch("/api/v1/admin/coupons/{id}", id).contentType(MediaType.APPLICATION_JSON).content(patch.toString()))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("C001"))
			.andExpect(jsonPath("$.error.data[0].field").value(field));
		assertThat(jdbc.queryForMap("SELECT name,description,total_quantity FROM coupon WHERE id = ?", id))
			.containsEntry("name", "쿠폰").containsEntry("description", "안내").containsEntry("total_quantity", 2);
		assertThat(preparedQuantity(id)).isEqualTo("2");
	}

	// 다섯 자리 이상 연도(+10000-01-01T00:00:00Z 등)는 시각 표기가 아니라 본문 읽기에서 400(C004)
	@ParameterizedTest
	@ValueSource(strings = {"0999-12-31T23:59:59Z", "9999-12-31T23:59:59.999999500Z"})
	void rejectsDatesOutsideMysqlRangeBeforePersistence(String time) throws Exception {
		String field = time.startsWith("0999") ? "usable_from" : "usable_until";
		assertInvalidCreate(valid().put(field, time));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM coupon", Long.class)).isZero();
		long id = create();
		mvc.perform(patch("/api/v1/admin/coupons/{id}", id).contentType(MediaType.APPLICATION_JSON)
			.content(mapper.createObjectNode().put(field, time).toString()))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("CP013"));
	}

	@Test
	void validatesIntervalsAtThePrecisionActuallyStoredInMysql() throws Exception {
		ObjectNode request = valid().put("issue_start_at", start.plusNanos(100).toInstant(ZoneOffset.UTC).toString())
			.put("issue_end_at", start.plusNanos(200).toInstant(ZoneOffset.UTC).toString());
		assertInvalidCreate(request);
	}

	@Test
	@DisplayName("UTF-16 코드 단위 255자 이름(이모지 127개와 한 글자)과 255자 설명을 저장하고 마이크로초 미만 시각은 반올림한다")
	void acceptsMaximumUnicodeTextAndRoundsSubMicrosecondInstants() throws Exception {
		ObjectNode request = valid().put("name", "😀".repeat(127) + "가").put("description", "가".repeat(255))
			.put("issue_start_at", start.plusNanos(789).toInstant(ZoneOffset.UTC).toString());
		mvc.perform(post("/api/v1/admin/coupons").contentType(MediaType.APPLICATION_JSON).content(request.toString()))
			.andExpect(status().isCreated());
		assertThat(jdbc.queryForObject("SELECT CHAR_LENGTH(name) FROM coupon", Integer.class)).isEqualTo(128);
		assertThat(jdbc.queryForObject("SELECT issue_start_at FROM coupon", LocalDateTime.class))
			.isEqualTo(start.plusNanos(1000));
	}

	@Test
	void patchNullsLeaveFieldsUnchangedAndStartedCampaignOnlyLocksIssuanceFields() throws Exception {
		long id = create();
		preparation.prepare(id);
		mvc.perform(patch("/api/v1/admin/coupons/{id}", id).contentType(MediaType.APPLICATION_JSON)
			.content("{\"description\":null,\"total_quantity\":null,\"max_discount_amount\":null}"))
			.andExpect(status().isOk());
		assertThat(jdbc.queryForMap("SELECT description,max_discount_amount FROM coupon WHERE id = ?", id))
			.containsEntry("description", "안내").containsEntry("max_discount_amount", 5000);
		jdbc.update("UPDATE coupon SET issue_start_at = UTC_TIMESTAMP(6) - INTERVAL 1 MINUTE WHERE id = ?", id);
		mvc.perform(patch("/api/v1/admin/coupons/{id}", id).contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"수정 이름\",\"description\":\"\",\"discount_value\":2000,\"total_quantity\":2}"))
			.andExpect(status().isOk());
		assertThat(jdbc.queryForMap("SELECT name,description,discount_value FROM coupon WHERE id = ?", id))
			.containsEntry("name", "수정 이름").containsEntry("description", "").containsEntry("discount_value", 2000);
		mvc.perform(patch("/api/v1/admin/coupons/{id}", id).contentType(MediaType.APPLICATION_JSON)
			.content(mapper.createObjectNode()
				.put("issue_end_at", start.plusDays(1).plusNanos(100).toInstant(ZoneOffset.UTC).toString()).toString()))
			.andExpect(status().isOk());
		for (String request : List.of("{\"total_quantity\":3}", "{\"is_active\":false}",
			"{\"issue_end_at\":\"" + start.plusDays(2).toInstant(ZoneOffset.UTC) + "\"}")) {
			mvc.perform(
				patch("/api/v1/admin/coupons/{id}", id).contentType(MediaType.APPLICATION_JSON).content(request))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("CP014"));
		}
		mvc.perform(patch("/api/v1/admin/coupons/{id}/quantity", id).contentType(MediaType.APPLICATION_JSON)
			.content("{\"total_quantity\":3}"))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("CP014"));
		assertThat(preparedQuantity(id)).isEqualTo("2");
	}

	@Test
	@DisplayName("필드 하나만 보고 판정하는 생성 조건을 어기면 400(C001)과 그 필드이고 행을 만들지 않는다")
	void rejectsInvalidFieldsWithFieldErrors() throws Exception {
		assertInvalidCreateField(valid().put("name", " "), "name");
		assertInvalidCreateField(valid().putNull("discount_type"), "discount_type");
		assertInvalidCreateField(valid().put("discount_value", 0), "discount_value");
		assertInvalidCreateField(valid().put("min_payment_price", -1), "min_payment_price");
		assertInvalidCreateField(valid().put("max_discount_amount", -1), "max_discount_amount");
		assertInvalidCreateField(valid().putNull("is_active"), "is_active");
		assertInvalidCreateField(valid().putNull("total_quantity"), "total_quantity");
		assertInvalidCreateField(valid().put("total_quantity", 0), "total_quantity");
		mvc.perform(post("/api/v1/admin/coupons").contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("C001"))
			.andExpect(jsonPath("$.error.data.length()").value(9));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM coupon", Long.class)).isZero();
	}

	@Test
	@DisplayName("필드 사이 조건(정률 100 초과, 기간 순서, 과거 발급 시작)을 어기면 400(CP013)이고 행을 만들지 않는다")
	void rejectsInvalidFinalConfigurationWithDomainError() throws Exception {
		for (ObjectNode request : List.of(valid().put("discount_type", "PERCENTAGE").put("discount_value", 101),
			valid().put("issue_end_at", start.toInstant(ZoneOffset.UTC).toString()),
			valid().put("usable_until", start.toInstant(ZoneOffset.UTC).toString()),
			valid().put("usable_until", start.plusHours(1).toInstant(ZoneOffset.UTC).toString()),
			valid().put("issue_start_at", databaseNow().minusSeconds(1).toInstant(ZoneOffset.UTC).toString()))) {
			assertInvalidCreate(request);
		}
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM coupon", Long.class)).isZero();
	}

	@Test
	void storesSupportedDateBoundariesWithoutDatabaseTruncation() throws Exception {
		ObjectNode request = valid().put("usable_from", "1000-01-01T00:00:00Z")
			.put("usable_until", "9999-12-31T23:59:59.999999Z");
		mvc.perform(post("/api/v1/admin/coupons").contentType(MediaType.APPLICATION_JSON).content(request.toString()))
			.andExpect(status().isCreated());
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

	private long create() throws Exception {
		mvc.perform(post("/api/v1/admin/coupons").contentType(MediaType.APPLICATION_JSON).content(valid().toString()))
			.andExpect(status().isCreated());
		return jdbc.queryForObject("SELECT MAX(id) FROM coupon", Long.class);
	}

	private void assertInvalidCreateField(ObjectNode body, String field) throws Exception {
		mvc.perform(post("/api/v1/admin/coupons").contentType(MediaType.APPLICATION_JSON).content(body.toString()))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("C001"))
			.andExpect(jsonPath("$.error.data.length()").value(1))
			.andExpect(jsonPath("$.error.data[0].field").value(field));
	}

	private void assertInvalidCreate(ObjectNode body) throws Exception {
		mvc.perform(post("/api/v1/admin/coupons").contentType(MediaType.APPLICATION_JSON).content(body.toString()))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("CP013"));
	}

	private ObjectNode valid() {
		return mapper.createObjectNode().put("name", "쿠폰").put("description", "안내")
			.put("discount_type", "FIXED_AMOUNT").put("discount_value", 1000)
			.put("max_discount_amount", 5000).put("is_active", true).put("total_quantity", 2)
			.put("issue_start_at", start.toInstant(ZoneOffset.UTC).toString())
			.put("issue_end_at", start.plusDays(1).toInstant(ZoneOffset.UTC).toString())
			.put("usable_from", start.toInstant(ZoneOffset.UTC).toString())
			.put("usable_until", start.plusDays(30).toInstant(ZoneOffset.UTC).toString());
	}
}
