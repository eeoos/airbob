package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.coupon.repository.CouponIssueUnitStore;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@MockElasticsearchAndS3
@DisplayName("목록에 없는 쿠폰 캠페인의 발급 거절 HTTP·MySQL 계약")
class CouponIssueVisibilityIntegrationTest extends ContainerContextTest {

	private static final long MEMBER = 10L;
	private static final long ADMIN = 40L;
	private static final long MISSING_COUPON_ID = 999_999L;

	@Autowired
	private WebApplicationContext context;
	@Autowired
	private JsonMapper jsonMapper;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@Autowired
	private CouponRepository coupons;
	@Autowired
	private CouponStockPreparationService preparation;
	@Autowired
	private CouponIssueUnitStore units;
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).build();
		jdbc.update("DELETE FROM coupon_issue_unit");
		jdbc.update("DELETE FROM member_coupon");
		jdbc.update("DELETE FROM coupon");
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

	enum HiddenState {
		INACTIVE,
		ENDED,
		UNPREPARED_BEFORE_START,
		UNPREPARED_OPEN
	}

	@ParameterizedTest
	@EnumSource(HiddenState.class)
	@DisplayName("목록에 없는 캠페인은 회원·관리자 모두 없는 캠페인과 같은 404(CP001)로 거절하고 재고를 쓰지 않는다")
	void rejectsHiddenCampaignLikeMissingOne(HiddenState state) {
		long couponId = hiddenCampaign(state);
		Response missing = issue(MEMBER, MISSING_COUPON_ID);

		assertThat(listedIds(MEMBER)).doesNotContain(couponId);
		for (long requester : List.of(MEMBER, ADMIN)) {
			Response response = issue(requester, couponId);
			assertThat(response.status()).isEqualTo(404);
			assertThat(response.body()).isEqualTo(missing.body());
		}
		assertThat(missing.status()).isEqualTo(404);
		assertThat(missing.code()).isEqualTo("CP001");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member_coupon", Integer.class)).isZero();
	}

	@Test
	@DisplayName("받은 캠페인이 끝나면 다시 요청해도 보유 여부(CP003) 대신 404(CP001)로 답한다")
	void hidesEndedCampaignEvenWhenAlreadyIssued() {
		long couponId = openCampaign();
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		end(couponId);

		Response response = issue(MEMBER, couponId);

		assertThat(response.status()).isEqualTo(404);
		assertThat(response.code()).isEqualTo("CP001");
	}

	@Test
	@DisplayName("관리자가 정책을 잠가 첫 시도가 실패한 뒤의 분류도 끝난 캠페인을 404(CP001)로 답한다")
	void classifiesEndedCampaignAsMissingAfterLockedAttempt() throws Exception {
		long couponId = openCampaign();
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		end(couponId);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);

		try (var executor = Executors.newSingleThreadExecutor()) {
			Future<?> lockHolder = executor.submit(() -> new TransactionTemplate(transactionManager)
				.executeWithoutResult(status -> {
					jdbc.queryForObject("SELECT id FROM coupon WHERE id = ? FOR UPDATE", Long.class, couponId);
					locked.countDown();
					await(release);
				}));
			try {
				assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

				Response response = issue(MEMBER, couponId);

				assertThat(response.status()).isEqualTo(404);
				assertThat(response.code()).isEqualTo("CP001");
			} finally {
				release.countDown();
				lockHolder.get(10, TimeUnit.SECONDS);
			}
		}
	}

	@Test
	@DisplayName("목록에 나오는 시작 전 캠페인은 409(CP005)로 답한다")
	void rejectsListedCampaignBeforeStart() {
		long couponId = preparedCampaign();

		Response response = issue(MEMBER, couponId);

		assertThat(listedIds(MEMBER)).contains(couponId);
		assertThat(response.status()).isEqualTo(409);
		assertThat(response.code()).isEqualTo("CP005");
	}

	private long hiddenCampaign(HiddenState state) {
		return switch (state) {
			case INACTIVE -> {
				long couponId = openCampaign();
				jdbc.update("UPDATE coupon SET is_active = false WHERE id = ?", couponId);
				yield couponId;
			}
			case ENDED -> {
				long couponId = openCampaign();
				end(couponId);
				yield couponId;
			}
			case UNPREPARED_BEFORE_START -> unpreparedCampaign();
			case UNPREPARED_OPEN -> {
				long couponId = unpreparedCampaign();
				open(couponId);
				yield couponId;
			}
		};
	}

	private long unpreparedCampaign() {
		LocalDateTime now = units.databaseNow();
		return coupons.saveAndFlush(Coupon.builder().name("숨은 캠페인").discountType(DiscountType.FIXED_AMOUNT)
			.discountValue(1000).totalQuantity(5).isActive(true)
			.issueStartAt(now.plusMinutes(10)).issueEndAt(now.plusHours(1))
			.usableFrom(now).usableUntil(now.plusDays(1)).build()).getId();
	}

	private long preparedCampaign() {
		long couponId = unpreparedCampaign();
		preparation.prepare(couponId);
		return couponId;
	}

	private long openCampaign() {
		long couponId = preparedCampaign();
		open(couponId);
		return couponId;
	}

	private void open(long couponId) {
		jdbc.update("UPDATE coupon SET issue_start_at = ? WHERE id = ?", units.databaseNow().minusSeconds(1), couponId);
	}

	private void end(long couponId) {
		LocalDateTime now = units.databaseNow();
		jdbc.update("UPDATE coupon SET issue_start_at = ?, issue_end_at = ? WHERE id = ?",
			now.minusHours(2), now.minusSeconds(1), couponId);
	}

	private List<Long> listedIds(long memberId) {
		Response response = call(memberId, MockMvcRequestBuilders.get("/api/v1/coupons?size=50"));
		List<Long> ids = new ArrayList<>();
		response.body().at("/data/infos").forEach(info -> ids.add(info.get("id").asLong()));
		return ids;
	}

	private Response issue(long memberId, long couponId) {
		return call(memberId, MockMvcRequestBuilders.post("/api/v1/coupons/{couponId}/issue", couponId));
	}

	private Response call(long memberId, MockHttpServletRequestBuilder request) {
		UserContext.set(new UserInfo(memberId));
		try {
			MvcResult result = mvc.perform(request).andReturn();
			return new Response(result.getResponse().getStatus(),
				jsonMapper.readTree(result.getResponse().getContentAsString()));
		} catch (Exception exception) {
			throw new IllegalStateException(exception);
		} finally {
			UserContext.clear();
		}
	}

	private void await(CountDownLatch latch) {
		try {
			if (!latch.await(10, TimeUnit.SECONDS)) {
				throw new IllegalStateException("timed out waiting for coupon lock release");
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(exception);
		}
	}

	private record Response(int status, JsonNode body) {

		String code() {
			return body.at("/error/code").asString();
		}
	}
}
