package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willReturn;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;
import java.util.stream.LongStream;
import java.util.stream.StreamSupport;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.http.Cookie;
import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.CouponIssueSavingService;
import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.coupon.CouponTimeProvider;
import kr.kro.airbob.core.domain.coupon.messaging.kafka.CouponIssuePublisher;
import kr.kro.airbob.core.domain.coupon.promotion.ManualPromotionDetailCacheTimeConfiguration;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.core.domain.coupon.redis.FixedCouponRedisTimeConfiguration;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.ManualTicker;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.SharedContainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 쿠폰 명세 시나리오를 HTTP 요청과 실제 MySQL, 쿠폰 전용 Redis로 확인하는 테스트의 기반
 * 세션 필터와 관리자 필터를 실제로 거치고, 캠페인 상태는 관리 API와 발급 API로만 만듦
 * 쿠폰이 읽는 세 시각(DB 시각, 애플리케이션 시각, 쿠폰 Redis 시각)을 함께 고정해 발급 전·중·종료와 경계 시각을 재현
 * 이벤트 상세 캐시의 단조 시계도 멈춰 두고, 상세를 볼 때마다 1초 넘겨 언제나 새로 읽음
 * 테스트마다 쿠폰·이벤트·회원 행과 발급 정보를 비우고 회원 셋(회원, 다른 회원, 관리자)과 발급 시작 전 시각으로 시작
 * 확정된 발급은 Kafka를 거치지 않고 바로 저장, 저장 전의 상태나 Kafka가 필요한 테스트는 publisher의 동작을 바꿈
 */
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@MockElasticsearchAndS3
@Import({FixedCouponRedisTimeConfiguration.class, ManualPromotionDetailCacheTimeConfiguration.class})
abstract class CouponApiScenarioSupport extends ContainerContextTest {

	static final String ADMIN_COUPONS = "/api/v1/admin/coupons";
	static final String ADMIN_PROMOTIONS = "/api/v1/admin/promotions";
	static final String PROMOTION_COUPONS = ADMIN_PROMOTIONS + "/{promotionId}/coupons";
	static final String PROMOTIONS = "/api/v1/promotions";
	static final String COUPONS = "/api/v1/coupons";
	static final String MY_COUPONS = "/api/v1/members/me/coupons";

	static final long MEMBER = 10L;
	static final long OTHER = 20L;
	static final long ADMIN = 40L;
	static final long MISSING_COUPON_ID = 999_999L;

	// 기본 캠페인의 일정과 그 전·중의 시각, 한국 시간으로 1월 5일 9시부터 그날 23시 59분 59초까지 발급하고 1월 31일까지 사용
	static final Instant BEFORE_START = Instant.parse("2027-01-01T00:00:00Z");
	static final Instant ISSUE_START = Instant.parse("2027-01-05T00:00:00Z");
	static final Instant DURING_ISSUE = Instant.parse("2027-01-05T03:00:00Z");
	static final Instant ISSUE_END = Instant.parse("2027-01-05T14:59:59Z");
	static final Instant USABLE_UNTIL = Instant.parse("2027-01-31T14:59:59Z");

	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	JsonMapper mapper;
	@MockitoSpyBean
	CouponReader couponReader;
	@MockitoSpyBean
	CouponTimeProvider timeProvider;
	@MockitoSpyBean
	CouponIssuePublisher publisher;
	@Autowired
	CouponIssueSavingService savingService;
	@Autowired
	private ManualTicker promotionDetailCacheTicker;
	@Autowired
	private MockMvc mvc;
	@Autowired
	private SessionRedisRepository sessionRedisRepository;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@Autowired
	private EntityManagerFactory entityManagerFactory;
	private final Set<Long> signedIn = ConcurrentHashMap.newKeySet();
	private volatile Instant now;
	private volatile AtomicInteger overlap;

	/** 하위 클래스가 @DynamicPropertySource 메서드에서 불러, 앱이 붙을 쿠폰 Redis를 정함 */
	static void registerCouponRedis(DynamicPropertyRegistry registry, CouponRedisContainer container) {
		registry.add("coupon.redis.host", () -> container.properties().host());
		registry.add("coupon.redis.port", () -> container.properties().port());
	}

	/** 앱이 붙은 쿠폰 Redis */
	abstract CouponRedisFixture redis();

	@BeforeEach
	void setUpScenario() {
		for (String table : List.of("coupon_issue_quarantine", "coupon_saved_count", "member_coupon",
			"coupon", "promotion", "member")) {
			jdbc.update("DELETE FROM " + table);
		}
		insertMember(MEMBER, "MEMBER");
		insertMember(OTHER, "MEMBER");
		insertMember(ADMIN, "ADMIN");
		willAnswer(call -> {
			awaitOverlap();
			return LocalDateTime.ofInstant(now, ZoneOffset.UTC);
		}).given(couponReader).readDatabaseNow();
		willAnswer(call -> LocalDateTime.ofInstant(now, ZoneOffset.UTC)).given(timeProvider).now();
		redis().clear();
		redis().markReady();
		moveTo(BEFORE_START);
		saveOnPublish();
	}

	/** 발행한 발급을 그 자리에서 저장, 201을 받은 쿠폰이 바로 쿠폰함에 나옴 */
	void saveOnPublish() {
		willAnswer(call -> {
			savingService.save(List.of(call.<CouponIssueId>getArgument(0)));
			return CompletableFuture.completedFuture(null);
		}).given(publisher).publish(any());
	}

	/** 저장을 기다리는 발급 가운데 그 회원들의 것만 저장, 회원을 주지 않으면 모두 저장 */
	void saveWaiting(Long... memberIds) {
		List<CouponIssueId> issueIds = redis().waiting("pending").stream().map(CouponIssueId::from)
			.filter(issueId -> memberIds.length == 0 || List.of(memberIds).contains(issueId.memberId())).toList();
		savingService.save(issueIds).ifPresent(unsavable -> {
			throw new AssertionError("Unsavable issue: " + unsavable);
		});
	}

	/** 브로커가 받았지만 아직 저장되지 않은 상태로 둠 */
	void acknowledgeWithoutSaving() {
		willReturn(CompletableFuture.completedFuture(null)).given(publisher).publish(any());
	}

	/** 서버 시각 고정 */
	void moveTo(Instant instant) {
		now = instant;
		redis().fixTime(instant);
	}

	/** 서버 시각과 이벤트 상세 캐시의 단조 시계가 함께 흐름 */
	void elapse(Duration duration) {
		moveTo(now.plus(duration));
		promotionDetailCacheTicker.advance(duration);
	}

	void moveToKoreanTime(String koreanTime) {
		moveTo(OffsetDateTime.parse(koreanTime + "+09:00").toInstant());
	}

	void insertMember(long id, String role) {
		jdbc.update("""
			INSERT INTO member (id, nickname, status, role, email, password, created_at, updated_at)
			VALUES (?, '쿠폰 회원', 'ACTIVE', ?, ?, 'synthetic-password-hash', NOW(6), NOW(6))
			""", id, role, "coupon-" + id + "@test.invalid");
	}

	/** 쿠폰을 받은 적 없는 새 회원 count명의 ID */
	List<Long> insertMembers(int count) {
		long first = jdbc.queryForObject("SELECT MAX(id) + 1 FROM member", Long.class);
		List<Long> ids = LongStream.range(first, first + count).boxed().toList();
		ids.forEach(id -> insertMember(id, "MEMBER"));
		return ids;
	}

	/** 기본 캠페인의 회차 만들기 본문, 최소 결제 금액과 최대 할인액은 없음 */
	ObjectNode campaign() {
		return mapper.createObjectNode().put("event_date", "2027-01-05").put("name", "겨울 여행 할인")
			.put("discount_type", "FIXED_AMOUNT").put("discount_value", 1000).put("total_quantity", 10)
			.put("issue_start_time", "09:00").put("issue_end_time", "23:59:59").put("usable_days", 27)
			.put("is_active", true);
	}

	Response requestCoupon(long promotionId, JsonNode body) {
		return call(ADMIN, json(MockMvcRequestBuilders.post(PROMOTION_COUPONS, promotionId), body.toString()));
	}

	long createCoupon(long promotionId, JsonNode body) {
		Response response = requestCoupon(promotionId, body);
		if (response.status() != 201) {
			throw new AssertionError("Promotion coupon creation failed: " + response);
		}
		return response.data().get("id").asLong();
	}

	/** 이벤트 날짜만 정한 만들기 본문 */
	ObjectNode couponOn(String eventDate) {
		return mapper.createObjectNode().put("event_date", eventDate);
	}

	/** 켜진 새 이벤트의 회차, 부를 때마다 이벤트가 달라 같은 날짜로 여러 개 만들 수 있음 */
	long create(JsonNode body) {
		return createCoupon(createActivePromotion(promotion()), body);
	}

	Response prepare(long couponId) {
		return call(ADMIN, MockMvcRequestBuilders.post(ADMIN_COUPONS + "/{id}/stock/prepare", couponId));
	}

	/** 재고까지 준비한 발급 시작 전 캠페인 */
	long createPrepared(JsonNode body) {
		long couponId = create(body);
		Response response = prepare(couponId);
		if (response.status() != 200) {
			throw new AssertionError("Stock preparation failed: " + response);
		}
		return couponId;
	}

	/** 재고까지 준비한 뒤 서버 시각이 발급 기간 안으로 옮겨진 캠페인 */
	long createOpen(JsonNode body) {
		long couponId = createPrepared(body);
		moveTo(DURING_ISSUE);
		return couponId;
	}

	Response update(long couponId, String body) {
		return call(ADMIN, json(MockMvcRequestBuilders.patch(ADMIN_COUPONS + "/{id}", couponId), body));
	}

	Response changeQuantity(long couponId, String body) {
		return call(ADMIN, json(MockMvcRequestBuilders.patch(ADMIN_COUPONS + "/{id}/quantity", couponId), body));
	}

	Response delete(long couponId) {
		return call(ADMIN, MockMvcRequestBuilders.delete(ADMIN_COUPONS + "/{id}", couponId));
	}

	Response issue(long memberId, long couponId) {
		return call(memberId, MockMvcRequestBuilders.post(COUPONS + "/{id}/issue", couponId));
	}

	Response getIssueStatus(long memberId, long couponId) {
		return call(memberId, MockMvcRequestBuilders.get(COUPONS + "/{id}/issue", couponId));
	}

	/** 확인 API가 200이면 발급 상태, 아니면 HTTP 상태와 오류 코드 */
	String issueStatus(long memberId, long couponId) {
		Response response = getIssueStatus(memberId, couponId);
		return response.status() == 200 ? response.data().get("status").asString() : response.outcome();
	}

	/** 관리자의 회차 조회 */
	Response getCoupons(long promotionId, String query) {
		return call(ADMIN, MockMvcRequestBuilders.get(PROMOTION_COUPONS + query, promotionId));
	}

	/** 조건을 모두 지킨 하루 100장짜리 이벤트 생성 본문, 선택 필드 다섯은 없음 */
	ObjectNode promotion() {
		return mapper.createObjectNode().put("name", "매일 정오 쿠폰").put("coupon_name", "고객 감사 쿠폰")
			.put("start_date", "2026-12-25").put("discount_type", "PERCENTAGE").put("discount_value", 10)
			.put("total_quantity", 100).put("issue_start_time", "12:00:00").put("issue_end_time", "23:59:59")
			.put("usable_days", 1);
	}

	Response requestPromotion(JsonNode body) {
		return call(ADMIN, json(MockMvcRequestBuilders.post(ADMIN_PROMOTIONS), body.toString()));
	}

	long createPromotion(JsonNode body) {
		Response response = requestPromotion(body);
		if (response.status() != 201) {
			throw new AssertionError("Promotion creation failed: " + response);
		}
		return response.data().get("id").asLong();
	}

	/** 이미지를 올리고 켠 이벤트 */
	long createActivePromotion(JsonNode body) {
		long promotionId = createPromotion(body);
		if (uploadPromotionImage(promotionId, promotionImage()).status() != 200) {
			throw new AssertionError("Promotion image upload failed: " + promotionId);
		}
		changePromotion(promotionId, "{\"is_active\":true}");
		return promotionId;
	}

	/** 관리자의 이벤트 상세 조회 */
	Response getPromotion(long promotionId) {
		return call(ADMIN, MockMvcRequestBuilders.get(ADMIN_PROMOTIONS + "/{id}", promotionId));
	}

	Response updatePromotion(long promotionId, String body) {
		return call(ADMIN, json(MockMvcRequestBuilders.patch(ADMIN_PROMOTIONS + "/{id}", promotionId), body));
	}

	/** 성공해야 하는 이벤트 수정 */
	void changePromotion(long promotionId, String body) {
		Response response = updatePromotion(promotionId, body);
		if (response.status() != 200) {
			throw new AssertionError("Promotion update failed: " + response);
		}
	}

	Response deletePromotion(long promotionId) {
		return call(ADMIN, MockMvcRequestBuilders.delete(ADMIN_PROMOTIONS + "/{id}", promotionId));
	}

	/** 회차를 여는 이벤트를 끔 */
	void turnOffPromotionOf(long couponId) {
		changePromotion(promotionOf(couponId), "{\"is_active\":false}");
	}

	/** 회차를 여는 이벤트의 ID */
	long promotionOf(long couponId) {
		return jdbc.queryForObject("SELECT promotion_id FROM coupon WHERE id = ?", Long.class, couponId);
	}

	Response uploadPromotionImage(long promotionId, MockMultipartFile image) {
		return call(ADMIN, MockMvcRequestBuilders.multipart(ADMIN_PROMOTIONS + "/{id}/image", promotionId).file(image));
	}

	/** 내용이 PNG인 이벤트 이미지 */
	MockMultipartFile promotionImage() {
		return new MockMultipartFile("image", "promotion.png", MediaType.IMAGE_PNG_VALUE,
			new byte[] {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1});
	}

	/** 회원이 보는 이벤트 목록 */
	Response viewPromotions(Long memberId) {
		return call(memberId, MockMvcRequestBuilders.get(PROMOTIONS));
	}

	/** 회원이 보는 이벤트 상세, 앞서 읽은 내용이 캐시에서 끝나도록 1초를 넘겨 언제나 새로 읽음 */
	Response viewPromotion(Long memberId, long promotionId) {
		promotionDetailCacheTicker.advance(Duration.ofSeconds(1));
		return viewPromotionAgain(memberId, promotionId);
	}

	/** 캐시의 시계를 넘기지 않아, 1초 안에 읽은 내용이 있으면 그것으로 답하는 이벤트 상세 */
	Response viewPromotionAgain(Long memberId, long promotionId) {
		return call(memberId, MockMvcRequestBuilders.get(PROMOTIONS + "/{id}", promotionId));
	}

	/** 회원이 보는 이벤트 상세의 오늘 회차, 없으면 null 노드 */
	JsonNode todayCoupon(long promotionId) {
		Response response = viewPromotion(MEMBER, promotionId);
		if (response.status() != 200) {
			throw new AssertionError("Promotion detail failed: " + response);
		}
		return response.data().get("coupon");
	}

	Response getMyCoupons(long memberId, String query) {
		return call(memberId, MockMvcRequestBuilders.get(MY_COUPONS + query));
	}

	/** 관리자의 회차 조회에 나오는 기본 캠페인 날짜의 그 회차, 서버 시각과 재고 준비 여부에 관계없이 나옴 */
	JsonNode managedCoupon(long couponId) {
		return find(getCoupons(promotionOf(couponId), "?from=2027-01-05&to=2027-01-05"), "id", couponId);
	}

	/** 쿠폰함(최대 50장)에서 그 캠페인의 쿠폰, 없으면 missing 노드 */
	JsonNode owned(long memberId, long couponId) {
		return find(getMyCoupons(memberId, "?size=50"), "coupon_id", couponId);
	}

	List<Long> ids(Response response, String field) {
		return StreamSupport.stream(response.data().get("infos").spliterator(), false)
			.map(item -> item.get(field).asLong()).toList();
	}

	/**
	 * 두 관리 요청을 겹쳐 보내고 보낸 순서대로 응답을 반환
	 * 먼저 온 요청을 쿠폰 행을 잠근 뒤 DB 시각을 읽는 자리에서, 나중 요청이 그 잠금을 기다리는 것이 보일 때까지 붙잡음
	 * 행 잠금이 없으면 나중 요청도 그 자리에 와서 둘 다 옛 값을 읽은 채 진행
	 * 10초 안에 겹치지 않으면 먼저 온 요청이 500으로 끝나 테스트 실패
	 */
	List<Response> callTogether(Supplier<Response> first, Supplier<Response> second) {
		overlap = new AtomicInteger();
		try (var executor = Executors.newFixedThreadPool(2)) {
			var firstResponse = executor.submit(first::get);
			var secondResponse = executor.submit(second::get);
			return List.of(firstResponse.get(20, TimeUnit.SECONDS), secondResponse.get(20, TimeUnit.SECONDS));
		} catch (Exception exception) {
			throw new IllegalStateException(exception);
		} finally {
			overlap = null;
		}
	}

	/**
	 * 이벤트를 바꾸는 두 요청을 겹쳐 보내고 보낸 순서대로 응답을 반환
	 * 두 요청이 모두 이벤트 행을 기다릴 때까지 그 행을 잡아, 잠그지 않고 읽는 요청은 옛 값을 읽은 채 진행
	 * 첫 요청이 기다리는 것을 본 뒤 두 번째를 보내, 먼저 기다린 첫 요청이 먼저 처리됨
	 * 10초 안에 차례로 기다리지 않으면 테스트 실패
	 */
	List<Response> callWhilePromotionLocked(long promotionId, Supplier<Response> first, Supplier<Response> second) {
		try (var executor = Executors.newFixedThreadPool(2)) {
			List<Future<Response>> responses = new TransactionTemplate(transactionManager).execute(status -> {
				jdbc.queryForObject("SELECT id FROM promotion WHERE id = ? FOR UPDATE", Long.class, promotionId);
				Future<Response> firstResponse = executor.submit(first::get);
				await().atMost(Duration.ofSeconds(10)).until(() -> SharedContainers.countLockWaits() == 1);
				Future<Response> secondResponse = executor.submit(second::get);
				await().atMost(Duration.ofSeconds(10)).until(() -> SharedContainers.countLockWaits() == 2);
				return List.of(firstResponse, secondResponse);
			});
			return List.of(responses.get(0).get(10, TimeUnit.SECONDS), responses.get(1).get(10, TimeUnit.SECONDS));
		} catch (Exception exception) {
			throw new IllegalStateException(exception);
		}
	}

	/** 실행하는 동안 보낸 SQL 수, 현재 시각은 테스트가 고정해 세지 않음 */
	long countSql(Runnable request) {
		return count(Statistics::getPrepareStatementCount, request);
	}

	/** 실행하는 동안 끝난 트랜잭션 수, SQL을 보내지 않은 트랜잭션 포함 */
	long countTransactions(Runnable request) {
		return count(Statistics::getTransactionCount, request);
	}

	private long count(ToLongFunction<Statistics> metric, Runnable request) {
		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		boolean enabled = statistics.isStatisticsEnabled();
		statistics.setStatisticsEnabled(true);
		try {
			long before = metric.applyAsLong(statistics);
			request.run();
			return metric.applyAsLong(statistics) - before;
		} finally {
			statistics.setStatisticsEnabled(enabled);
		}
	}

	private void awaitOverlap() {
		AtomicInteger arrivals = overlap;
		if (arrivals != null && arrivals.incrementAndGet() == 1) {
			await().atMost(Duration.ofSeconds(10))
				.until(() -> arrivals.get() > 1 || SharedContainers.hasLockWaits());
		}
	}

	/** 세션이 없는 요청은 memberId가 null */
	Response call(Long memberId, AbstractMockHttpServletRequestBuilder<?> request) {
		if (memberId != null) {
			request.cookie(session(memberId));
		}
		try {
			MvcResult result = mvc.perform(request).andReturn();
			if (result.getRequest().isAsyncStarted()) {
				// 발급 API는 요청 스레드를 돌려준 뒤 답하므로 결과를 기다려 이어서 응답
				result = mvc.perform(MockMvcRequestBuilders.asyncDispatch(result)).andReturn();
			}
			MockHttpServletResponse response = result.getResponse();
			return new Response(response.getStatus(), mapper.readTree(response.getContentAsString()));
		} catch (Exception exception) {
			throw new IllegalStateException(exception);
		}
	}

	MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
		return request.contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private Cookie session(long memberId) {
		String sessionId = "coupon-scenario-" + memberId;
		// 동시 요청이 저장 전의 세션으로 인증하지 않도록 저장한 뒤에 로그인한 회원으로 표시
		if (!signedIn.contains(memberId)) {
			sessionRedisRepository.save(sessionId, memberId);
			signedIn.add(memberId);
		}
		return new Cookie("SESSION_ID", sessionId);
	}

	private JsonNode find(Response response, String field, long id) {
		return StreamSupport.stream(response.data().get("infos").spliterator(), false)
			.filter(item -> item.get(field).asLong() == id)
			.findFirst()
			.orElse(mapper.missingNode());
	}

	record Response(int status, JsonNode body) {

		JsonNode data() {
			return body.get("data");
		}

		String code() {
			return body.at("/error/code").asString();
		}

		/** 상태와 오류 코드, 성공이면 코드 자리가 빈 문자열 */
		String outcome() {
			return status + "/" + code();
		}

		List<String> errorFields() {
			return StreamSupport.stream(body.at("/error/data").spliterator(), false)
				.map(error -> error.get("field").asString())
				.toList();
		}
	}
}
