package kr.kro.airbob.core.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.api.controller.v1.reservation.request.ReservationRequestDto;
import kr.kro.airbob.core.api.controller.v1.reservation.response.ReservationResponseDto;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.Address;
import kr.kro.airbob.core.domain.accommodation.OccupancyPolicy;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.accommodation.repository.AddressRepository;
import kr.kro.airbob.core.domain.accommodation.repository.OccupancyPolicyRepository;
import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.MemberCoupon;
import kr.kro.airbob.core.domain.coupon.MemberCouponFixture;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindow;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import kr.kro.airbob.core.domain.reservation.policy.ReservationStayPricePolicy;
import kr.kro.airbob.core.domain.reservation.repository.ReservationHistoryRepository;
import kr.kro.airbob.core.domain.reservation.repository.ReservationQuoteRepository;
import kr.kro.airbob.core.domain.reservation.repository.ReservationRepository;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.messaging.outbox.infrastructure.jpa.OutboxMessageRepository;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.PromotionFixture;

@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@Import(ReservationQuoteFlowIntegrationTest.QuoteFlowClockConfiguration.class)
@DisplayName("실제 MySQL 예약 견적·V1 checkout 흐름")
@MockElasticsearchAndS3
class ReservationQuoteFlowIntegrationTest extends ContainerContextTest {

	private static final Instant NOW = Instant.parse("2026-08-25T03:00:00Z");
	private static final String TIME_ZONE_ID = "Asia/Seoul";
	private static final LocalDate BOOKING_WINDOW_START = LocalDate.of(2026, 8, 25);
	private static final LocalDate CHECK_IN = LocalDate.of(2026, 9, 10);
	private static final LocalDate CHECK_OUT = LocalDate.of(2026, 9, 13);
	private static final long NIGHTLY_PRICE = 120_000L;
	private static final long SUBTOTAL = NIGHTLY_PRICE * 3;

	@Autowired
	private AdjustableClock clock;
	@Autowired
	private ReservationQuoteService quoteService;
	@Autowired
	private ReservationCheckoutService checkoutService;
	@Autowired
	private ReservationQueryService reservationQueryService;
	@Autowired
	private ReservationQuoteRepository quoteRepository;
	@Autowired
	private ReservationRepository reservationRepository;
	@Autowired
	private ReservationInventoryManager inventoryManager;
	@Autowired
	private ReservationHistoryRepository historyRepository;
	@Autowired
	private OutboxMessageRepository outboxRepository;
	@Autowired
	private MemberRepository memberRepository;
	@Autowired
	private AccommodationRepository accommodationRepository;
	@Autowired
	private AddressRepository addressRepository;
	@Autowired
	private OccupancyPolicyRepository occupancyPolicyRepository;
	@Autowired
	private CouponRepository couponRepository;
	@Autowired
	private MemberCouponRepository memberCouponRepository;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private RequestMappingHandlerMapping requestMappingHandlerMapping;

	@MockitoBean
	private BookingWindowProvider bookingWindowProvider;

	private Member host;
	private Member guest;
	private Accommodation accommodation;

	@BeforeEach
	void setUp() {
		clock.set(NOW);
		given(bookingWindowProvider.currentFor(TIME_ZONE_ID, NOW))
			.willReturn(BookingWindow.startingOn(BOOKING_WINDOW_START));
		clearRows();
		createFixture();
	}

	@AfterEach
	void tearDown() {
		jdbcTemplate.execute("DROP TRIGGER IF EXISTS reservation_quote_checkout_reject_history");
		clearRows();
	}

	@Test
	@DisplayName("견적 생성은 가격을 저장하지만 예약·이력·outbox·쿠폰을 점유하지 않는다")
	void quoteCreationDoesNotHoldInventoryOrConsumeCoupon() {
		Coupon coupon = issueFixedCoupon(30_000);

		ReservationResponseDto.Quote response = createQuote(coupon.getId());

		assertThat(response.inventoryHeld()).isFalse();
		assertThat(response.nightlyPrice()).isEqualTo(NIGHTLY_PRICE);
		assertThat(response.nights()).isEqualTo(3L);
		assertThat(response.subtotal()).isEqualTo(SUBTOTAL);
		assertThat(response.discountAmount()).isEqualTo(30_000L);
		assertThat(response.amount()).isEqualTo(330_000L);
		assertThat(reservationRepository.count()).isZero();
		assertThat(historyRepository.count()).isZero();
		assertThat(outboxRepository.count()).isZero();
		assertThat(memberCoupon(coupon).isUsed()).isFalse();

		ReservationQuote persisted = quote(response.quoteUid());
		assertThat(persisted.getReservationId()).isNull();
		assertThat(persisted.getCheckedOutAt()).isNull();
	}

	@Test
	@DisplayName("실제 애플리케이션에는 V1 예약 쓰기 경로만 등록된다")
	void applicationRegistersOnlyV1ReservationWriteRoutes() {
		assertThat(requestMappingHandlerMapping.getHandlerMethods().keySet())
			.flatExtracting(mapping -> mapping.getPatternValues())
			.contains(
				"/api/v1/reservation-quotes",
				"/api/v1/reservations",
				"/api/v1/reservations/{reservationUid}/hold",
				"/api/v1/reservations/{reservationUid}/payment-attempts")
			.doesNotContain(
				"/api/v2/reservation-quotes",
				"/api/v2/reservations",
				"/api/v2/reservations/{reservationUid}/hold",
				"/api/v2/reservations/{reservationUid}/payment-attempts");
	}

	@Test
	@DisplayName("V1 checkout은 견적을 재검증한 뒤 정확히 15분 결제 hold를 시작한다")
	void checkoutStartsFifteenMinutePaymentHold() {
		Coupon coupon = issueFixedCoupon(30_000);
		ReservationResponseDto.Quote quote = createQuote(coupon.getId());

		ReservationResponseDto.Ready ready = checkout(quote, "quote-checkout-hold", "늦은 체크인 예정입니다");

		assertThat(ready.status()).isEqualTo(ReservationStatus.PAYMENT_PENDING);
		assertThat(ready.holdExpiresAt()).isEqualTo(NOW.plusSeconds(15 * 60));
		assertThat(ready.serverTime()).isEqualTo(NOW);
		assertThat(ready.subtotal()).isEqualTo(SUBTOTAL);
		assertThat(ready.discountAmount()).isEqualTo(30_000L);
		assertThat(ready.amount()).isEqualTo(330_000L);
		assertThat(reservationRepository.count()).isOne();
		assertThat(historyRepository.count()).isOne();
		assertThat(memberCoupon(coupon).isUsed()).isTrue();

		ReservationQuote persisted = quote(quote.quoteUid());
		assertThat(persisted.getReservationId()).isNotNull();
		assertThat(persisted.getCheckedOutAt()).isEqualTo(NOW);
		assertThat(jdbcTemplate.queryForObject(
			"SELECT expires_at FROM reservation WHERE id = ?",
			Timestamp.class,
			persisted.getReservationId()).toInstant())
			.isEqualTo(NOW.plusSeconds(15 * 60));
		assertThat(jdbcTemplate.queryForMap("""
			SELECT payment_attempt_required, payment_attempt_uid, payment_attempt_consumed_at
			FROM reservation
			WHERE id = ?
			""", persisted.getReservationId()))
			.containsEntry("payment_attempt_required", true)
			.containsEntry("payment_attempt_uid", null)
			.containsEntry("payment_attempt_consumed_at", null);
	}

	@Test
	@DisplayName("성공한 checkout은 시간이 지난 뒤에도 같은 멱등성 키로 기존 예약을 재생하며 hold를 연장하지 않는다")
	void successfulCheckoutReplaysWithoutExtendingTheHold() {
		ReservationResponseDto.Quote quote = createQuote(null);
		String idempotencyKey = "quote-replay-after-delay";
		String requestMessage = "동일 요청 재시도";
		ReservationResponseDto.Ready first = checkout(quote, idempotencyKey, requestMessage);
		clock.set(NOW.plusSeconds(10 * 60));

		ReservationResponseDto.Ready replayed = checkout(quote, idempotencyKey, requestMessage);

		assertThat(replayed.reservationUid()).isEqualTo(first.reservationUid());
		assertThat(replayed.holdExpiresAt()).isEqualTo(first.holdExpiresAt());
		assertThat(replayed.status()).isEqualTo(ReservationStatus.PAYMENT_PENDING);
		assertThat(reservationRepository.count()).isOne();
		assertThat(historyRepository.count()).isOne();
		assertThat(checkoutRequestCount()).isOne();
	}

	@Test
	@DisplayName("견적 생성 1시간 뒤에도 현재 조건이 같으면 checkout하고 그 시점부터 15분 hold를 시작한다")
	void delayedCheckoutRevalidatesAndStartsAFreshFifteenMinuteHold() {
		Coupon coupon = issueFixedCoupon(30_000);
		ReservationResponseDto.Quote quote = createQuote(coupon.getId());
		Instant checkoutAt = NOW.plusSeconds(60 * 60);
		advanceClock(checkoutAt);

		ReservationResponseDto.Ready ready = checkout(quote, "delayed-quote-checkout", null);

		assertThat(ready.status()).isEqualTo(ReservationStatus.PAYMENT_PENDING);
		assertThat(ready.holdExpiresAt()).isEqualTo(checkoutAt.plusSeconds(15 * 60));
		assertThat(ready.serverTime()).isEqualTo(checkoutAt);
		assertThat(ready.amount()).isEqualTo(330_000L);
		assertThat(memberCoupon(coupon).isUsed()).isTrue();
		assertThat(quote(quote.quoteUid()).getCheckedOutAt()).isEqualTo(checkoutAt);
		assertThat(reservationRepository.count()).isOne();
		assertThat(checkoutRequestCount()).isOne();
	}

	@Test
	@DisplayName("busy checkout은 상태를 소비하지 않으며 5분이 지나도 재시도할 수 있다")
	void busyCheckoutCanRetryAfterFormerQuoteExpiry() throws Exception {
		ReservationResponseDto.Quote quote = createQuote(null);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch lockAcquired = new CountDownLatch(1);
		CountDownLatch releaseLock = new CountDownLatch(1);
		TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

		Future<?> lockHolder = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
			accommodationRepository.findByIdForUpdate(accommodation.getId()).orElseThrow();
			lockAcquired.countDown();
			await(releaseLock);
		}));
		assertThat(lockAcquired.await(10, TimeUnit.SECONDS)).isTrue();

		Future<ReservationResponseDto.Ready> checkout = executor
			.submit(() -> checkout(quote, "quote-retry-after-contention", null));
		try {
			assertThatThrownBy(() -> checkout.get(2, TimeUnit.SECONDS))
				.isInstanceOf(ExecutionException.class)
				.cause()
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_INVENTORY_BUSY));
			assertQuoteAndCheckoutRemainUnconsumed(quote.quoteUid());
		} finally {
			releaseLock.countDown();
		}

		try {
			lockHolder.get(10, TimeUnit.SECONDS);
		} finally {
			executor.shutdownNow();
			executor.awaitTermination(10, TimeUnit.SECONDS);
		}

		Instant retryAt = NOW.plusSeconds(10 * 60);
		advanceClock(retryAt);
		ReservationResponseDto.Ready ready = checkout(quote, "quote-retry-after-contention", null);
		assertThat(ready.holdExpiresAt()).isEqualTo(retryAt.plusSeconds(15 * 60));
		assertThat(reservationRepository.count()).isOne();
		assertThat(checkoutRequestCount()).isOne();
	}

	@Test
	@DisplayName("다른 회원의 quote는 존재하지 않는 quote와 같은 오류로 거절한다")
	void checkoutDoesNotRevealAnotherMembersQuote() {
		ReservationResponseDto.Quote quote = createQuote(null);
		Member outsider = memberRepository.save(
			Member.builder().email("quote-outsider@test.com").nickname("quote-outsider")
				.password("synthetic-password-hash").build());

		assertThatThrownBy(() -> ReservationResponseDto.Ready.from(checkoutService.checkout(
			checkoutRequest(quote, null).toCheckout(), outsider.getId(), "cross-member-quote")))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_QUOTE_NOT_FOUND));

		assertQuoteAndCheckoutRemainUnconsumed(quote.quoteUid());
	}

	@Test
	@DisplayName("숙소 호스트 본인의 견적은 403(R027)으로 거절하고 견적을 저장하지 않는다")
	void rejectsQuoteForOwnAccommodation() {
		assertThatThrownBy(() -> createQuote(host, null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.RESERVATION_OWN_ACCOMMODATION_DENIED));

		assertThat(quoteRepository.count()).isZero();
	}

	@Test
	@DisplayName("자기 숙소 견적이 남아 있어도 체크아웃은 날짜 재고를 잠그기 전에 403(R027)으로 거절하고 견적·멱등성 키를 소비하지 않는다")
	void rejectsCheckoutOfOwnAccommodationBeforeLockingInventory() throws Exception {
		ReservationQuote hostQuote = quoteRepository.save(ReservationQuote.create(
			host.getId(),
			new NewReservationQuote(accommodation.getId(), CHECK_IN, CHECK_OUT, 2, null),
			accommodation.getName(),
			"KRW",
			ReservationStayPricePolicy.calculate(NIGHTLY_PRICE, CHECK_IN, CHECK_OUT),
			0L,
			NOW));
		ExecutorService executor = Executors.newSingleThreadExecutor();
		CountDownLatch lockAcquired = new CountDownLatch(1);
		CountDownLatch releaseLock = new CountDownLatch(1);
		Future<?> inventoryLockHolder = executor.submit(() -> new TransactionTemplate(transactionManager)
			.executeWithoutResult(status -> {
				jdbcTemplate.queryForList("""
					SELECT stay_date FROM accommodation_inventory_day
					WHERE accommodation_id = ? AND stay_date >= ? AND stay_date < ?
					FOR UPDATE
					""", accommodation.getId(), CHECK_IN, CHECK_OUT);
				lockAcquired.countDown();
				await(releaseLock);
			}));
		try {
			assertThat(lockAcquired.await(10, TimeUnit.SECONDS)).isTrue();

			assertThatThrownBy(() -> checkoutService.checkout(
				new ReservationRequestDto.Checkout(hostQuote.getQuoteUid(), null).toCheckout(),
				host.getId(),
				"own-accommodation-checkout"))
				.as("재고 행 잠금을 시도했다면 R025(잠금 경합)")
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType())
						.isEqualTo(ErrorType.RESERVATION_OWN_ACCOMMODATION_DENIED));
		} finally {
			releaseLock.countDown();
			inventoryLockHolder.get(10, TimeUnit.SECONDS);
			executor.shutdownNow();
		}

		assertQuoteAndCheckoutRemainUnconsumed(hostQuote.getQuoteUid());
		assertThat(jdbcTemplate.queryForObject("""
			SELECT COUNT(*) FROM accommodation_inventory_day
			WHERE accommodation_id = ? AND stay_date >= ? AND stay_date < ? AND state <> 'FREE'
			""", Long.class, accommodation.getId(), CHECK_IN, CHECK_OUT)).isZero();
	}

	@Test
	@DisplayName("quote 생성 뒤 날짜가 점유되면 checkout은 quote·쿠폰·멱등성 키를 소비하지 않는다")
	void inventoryClaimedAfterQuoteCreationRejectsCheckoutAtomically() {
		Coupon coupon = issueFixedCoupon(30_000);
		ReservationResponseDto.Quote quote = createQuote(coupon.getId());
		advanceClock(NOW.plusSeconds(60 * 60));
		Member competitor = memberRepository.save(
			Member.builder().email("quote-competitor@test.com").nickname("quote-competitor")
				.password("synthetic-password-hash").build());
		ReservationResponseDto.Quote competitorQuote = createQuote(competitor, null);
		ReservationResponseDto.Ready.from(checkoutService.checkout(
			new ReservationRequestDto.Checkout(competitorQuote.quoteUid(), null).toCheckout(),
			competitor.getId(),
			"competing-reservation"));

		assertThatThrownBy(() -> checkout(quote, "quote-inventory-conflict", null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_CONFLICT));

		ReservationQuote persisted = quote(quote.quoteUid());
		assertThat(persisted.getReservationId()).isNull();
		assertThat(persisted.getCheckedOutAt()).isNull();
		assertThat(memberCoupon(coupon).isUsed()).isFalse();
		assertThat(checkoutRequestCount())
			.as("실패한 checkout 키는 롤백되고 경쟁 checkout 키만 남아야 한다")
			.isOne();
		assertThat(reservationRepository.count()).isOne();
		assertThat(historyRepository.count()).isOne();
	}

	@ParameterizedTest
	@ValueSource(strings = {"DELETED", "DORMANT"})
	@DisplayName("게스트가 활성이 아니게 되어도 그 확정 예약은 날짜를 계속 점유해 같은 날짜 체크아웃을 거절하고, 재고는 그대로이며 호스트의 목록·상세에 남는다")
	void inactiveGuestConfirmedReservationKeepsOccupyingDates(String status) {
		Member competitor = memberRepository.save(
			Member.builder().email("inactive-guest-competitor@test.com").nickname("inactive-competitor")
				.password("synthetic-password-hash").build());
		ReservationResponseDto.Quote competitorQuote = createQuote(competitor, null);
		checkout(createQuote(null), "inactive-guest-reservation", null);
		// 결제가 끝난 확정 예약(날짜 행 OCCUPIED)으로 만든 뒤 게스트를 활성이 아니게 하고 결제 hold 시간을 넘김
		jdbcTemplate.update("UPDATE reservation SET status = 'CONFIRMED'");
		jdbcTemplate.update("UPDATE accommodation_inventory_day SET state = 'OCCUPIED', hold_expires_at = NULL "
			+ "WHERE reservation_id IS NOT NULL");
		jdbcTemplate.update("UPDATE member SET status = ? WHERE id = ?", status, guest.getId());
		advanceClock(NOW.plusSeconds(60 * 60));
		List<Map<String, Object>> inventory = inventoryRows();

		assertThatThrownBy(() -> checkoutService.checkout(
			new ReservationRequestDto.Checkout(competitorQuote.quoteUid(), null).toCheckout(),
			competitor.getId(),
			"inactive-guest-competitor"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_CONFLICT));
		assertThat(reservationRepository.findAll()).singleElement()
			.satisfies(reservation -> {
				assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
				assertThat(reservation.getGuest().getId()).isEqualTo(guest.getId());
			});
		assertThat(inventoryRows()).isEqualTo(inventory);
		UUID reservationUid = reservationRepository.findAll().getFirst().getReservationUid();
		assertThat(reservationQueryService.getHostReservations(host.getId(),
			new CursorRequest.CursorPageRequest(null, null, null), ReservationFilterType.UPCOMING).reservations())
			.extracting(HostReservationListProjection::reservationUid).containsExactly(reservationUid);
		assertThat(reservationQueryService.getHostReservationDetail(reservationUid, host.getId()).status())
			.isEqualTo(ReservationStatus.CONFIRMED);
	}

	private List<Map<String, Object>> inventoryRows() {
		return jdbcTemplate.queryForList("""
			SELECT stay_date, state, reservation_id, hold_expires_at FROM accommodation_inventory_day
			WHERE accommodation_id = ? ORDER BY stay_date
			""", accommodation.getId());
	}

	@Test
	@DisplayName("견적 이후 숙소 가격이 바뀌면 stale로 거절하고 checkout 전체를 롤백한다")
	void priceChangeRejectsStaleQuoteAndRollsBack() {
		Coupon coupon = issueFixedCoupon(30_000);
		ReservationResponseDto.Quote quote = createQuote(coupon.getId());
		advanceClock(NOW.plusSeconds(60 * 60));
		jdbcTemplate.update(
			"UPDATE accommodation SET base_price = ?, updated_at = CURRENT_TIMESTAMP(6) WHERE id = ?",
			NIGHTLY_PRICE + 10_000,
			accommodation.getId());

		assertThatThrownBy(() -> checkout(quote, "quote-stale-price", null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_QUOTE_STALE));

		assertQuoteAndCheckoutRemainUnconsumed(quote.quoteUid());
		assertThat(memberCoupon(coupon).isUsed()).isFalse();
	}

	@Test
	@DisplayName("오래된 견적의 쿠폰이 비활성화되면 checkout은 예약과 쿠폰을 소비하지 않는다")
	void delayedCheckoutRejectsCouponThatIsNoLongerApplicable() {
		Coupon coupon = issueFixedCoupon(30_000);
		ReservationResponseDto.Quote quote = createQuote(coupon.getId());
		advanceClock(NOW.plusSeconds(60 * 60));
		jdbcTemplate.update("UPDATE coupon SET is_active = FALSE WHERE id = ?", coupon.getId());

		assertThatThrownBy(() -> checkout(quote, "delayed-quote-inactive-coupon", null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_NOT_APPLICABLE));

		assertQuoteAndCheckoutRemainUnconsumed(quote.quoteUid());
		assertThat(memberCoupon(coupon).isUsed()).isFalse();
	}

	@Test
	@DisplayName("동일 quote와 멱등성 키의 동시 checkout은 하나의 예약 UID로 수렴한다")
	void concurrentSameQuoteAndKeyConvergesOnOneReservation() throws InterruptedException {
		int threadCount = 8;
		ReservationResponseDto.Quote quote = createQuote(null);
		ReservationRequestDto.Checkout request = checkoutRequest(quote, "동시 checkout");
		String idempotencyKey = "same-quote-concurrent-key";
		ExecutorService executor = Executors.newFixedThreadPool(threadCount);
		CountDownLatch ready = new CountDownLatch(threadCount);
		CountDownLatch start = new CountDownLatch(1);
		CountDownLatch done = new CountDownLatch(threadCount);
		List<String> reservationUids = java.util.Collections.synchronizedList(new ArrayList<>());
		List<Throwable> failures = java.util.Collections.synchronizedList(new ArrayList<>());

		try {
			for (int index = 0; index < threadCount; index++) {
				executor.submit(() -> {
					try {
						ready.countDown();
						start.await();
						reservationUids.add(ReservationResponseDto.Ready.from(checkoutService.checkout(
							request.toCheckout(), guest.getId(), idempotencyKey)).reservationUid());
					} catch (Throwable failure) {
						failures.add(failure);
					} finally {
						done.countDown();
					}
				});
			}

			assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();
		} finally {
			executor.shutdownNow();
			executor.awaitTermination(10, TimeUnit.SECONDS);
		}

		assertThat(failures).isEmpty();
		assertThat(reservationUids).hasSize(threadCount).containsOnly(reservationUids.getFirst());
		assertThat(ReservationResponseDto.Ready
			.from(checkoutService.checkout(request.toCheckout(), guest.getId(), idempotencyKey))
			.reservationUid()).isEqualTo(reservationUids.getFirst());
		assertThat(reservationRepository.count()).isOne();
		assertThat(historyRepository.count()).isOne();
		assertThat(checkoutRequestCount()).isOne();
		assertThat(quote(quote.quoteUid()).getReservationId()).isNotNull();
	}

	@Test
	@DisplayName("같은 멱등성 키도 회원이 다르면 각 회원의 quote와 예약으로 격리된다")
	void idempotencyKeyIsScopedByMember() {
		Member otherGuest = memberRepository.save(
			Member.builder().email("quote-other@test.com").nickname("quote-other").password("synthetic-password-hash")
				.build());
		ReservationResponseDto.Quote firstQuote = createQuote(null);
		LocalDate otherCheckIn = CHECK_OUT.plusDays(1);
		ReservationResponseDto.Quote secondQuote = createQuote(
			otherGuest, otherCheckIn, otherCheckIn.plusDays(2), null);
		String sharedKey = "same-key-different-members";

		ReservationResponseDto.Ready first = ReservationResponseDto.Ready.from(checkoutService.checkout(
			new ReservationRequestDto.Checkout(firstQuote.quoteUid(), null).toCheckout(),
			guest.getId(),
			sharedKey));
		ReservationResponseDto.Ready second = ReservationResponseDto.Ready.from(checkoutService.checkout(
			new ReservationRequestDto.Checkout(secondQuote.quoteUid(), null).toCheckout(),
			otherGuest.getId(),
			sharedKey));

		assertThat(second.reservationUid()).isNotEqualTo(first.reservationUid());
		assertThat(reservationRepository.count()).isEqualTo(2L);
		assertThat(checkoutRequestCount()).isEqualTo(2L);
	}

	@Test
	@DisplayName("이미 checkout된 quote를 다른 멱등성 키로 사용하면 충돌한다")
	void consumedQuoteWithDifferentKeyConflicts() {
		ReservationResponseDto.Quote quote = createQuote(null);
		ReservationResponseDto.Ready first = checkout(quote, "quote-first-checkout", null);

		assertThatThrownBy(() -> checkout(quote, "quote-second-checkout", null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.RESERVATION_QUOTE_ALREADY_CHECKED_OUT));

		assertThat(reservationRepository.count()).isOne();
		assertThat(historyRepository.count()).isOne();
		assertThat(checkoutRequestCount()).isOne();
		assertThat(quote(quote.quoteUid()).getReservationId())
			.isEqualTo(reservationId(first.reservationUid()));
	}

	@Test
	@DisplayName("checkout 트랜잭션 실패는 quote·멱등성 키·쿠폰을 소비하지 않아 같은 키로 재시도할 수 있다")
	void failedCheckoutLeavesQuoteAndIdempotencyUnconsumed() {
		Coupon coupon = issueFixedCoupon(30_000);
		ReservationResponseDto.Quote quote = createQuote(coupon.getId());
		String idempotencyKey = "quote-checkout-rollback";
		jdbcTemplate.execute("""
			CREATE TRIGGER reservation_quote_checkout_reject_history
			BEFORE INSERT ON reservation_history
			FOR EACH ROW
			SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced quote checkout failure'
			""");

		try {
			assertThatThrownBy(() -> checkout(quote, idempotencyKey, "rollback retry"))
				.isInstanceOf(DataAccessException.class);
		} finally {
			jdbcTemplate.execute("DROP TRIGGER IF EXISTS reservation_quote_checkout_reject_history");
		}

		assertQuoteAndCheckoutRemainUnconsumed(quote.quoteUid());
		assertThat(memberCoupon(coupon).isUsed()).isFalse();

		ReservationResponseDto.Ready retried = checkout(quote, idempotencyKey, "rollback retry");

		assertThat(retried.reservationUid()).isNotBlank();
		assertThat(reservationRepository.count()).isOne();
		assertThat(historyRepository.count()).isOne();
		assertThat(checkoutRequestCount()).isOne();
		assertThat(memberCoupon(coupon).isUsed()).isTrue();
	}

	private void advanceClock(Instant now) {
		clock.set(now);
		given(bookingWindowProvider.currentFor(TIME_ZONE_ID, now))
			.willReturn(BookingWindow.startingOn(BOOKING_WINDOW_START));
	}

	private void createFixture() {
		host = memberRepository.save(
			Member.builder().email("quote-host@test.com").nickname("quote-host").password("synthetic-password-hash")
				.build());
		guest = memberRepository.save(
			Member.builder().email("quote-guest@test.com").nickname("quote-guest").password("synthetic-password-hash")
				.build());
		accommodation = accommodationRepository.save(Accommodation.builder()
			.name("Quote flow accommodation")
			.basePrice(NIGHTLY_PRICE)
			.currency("KRW")
			.address(Address.builder().city("서울").street("양화로").postalCode("04000").latitude(37.5665).longitude(126.978)
				.country("KR").build())
			.occupancyPolicy(OccupancyPolicy.builder().infantOccupancy(0).petOccupancy(0).maxOccupancy(4).build())
			.member(host)
			.checkInTime(LocalTime.of(15, 0))
			.checkOutTime(LocalTime.of(11, 0))
			.timeZoneId(TIME_ZONE_ID)
			.status(AccommodationStatus.PUBLISHED)
			.description("설명")
			.type("HOUSE")
			.build());
		inventoryManager.seed(
			accommodation.getId(), BOOKING_WINDOW_START, BOOKING_WINDOW_START.plusMonths(3));
	}

	private Coupon issueFixedCoupon(int discountAmount) {
		Coupon coupon = couponRepository.save(Coupon.builder()
			.promotionId(PromotionFixture.insert(jdbcTemplate))
			.eventDate(LocalDate.of(2025, 1, 1))
			.name(discountAmount + "원 할인")
			.discountType(DiscountType.FIXED_AMOUNT)
			.discountValue(discountAmount)
			.issueStartAt(LocalDateTime.of(2025, 1, 1, 0, 0))
			.issueEndAt(LocalDateTime.of(2030, 1, 1, 0, 0))
			.usableFrom(LocalDateTime.of(2025, 1, 1, 0, 0))
			.usableUntil(LocalDateTime.of(2030, 1, 1, 0, 0))
			.isActive(true)
			.build());
		memberCouponRepository.save(MemberCouponFixture.issued(guest, coupon));
		return coupon;
	}

	private ReservationResponseDto.Quote createQuote(Long couponId) {
		return createQuote(guest, couponId);
	}

	private ReservationResponseDto.Quote createQuote(Member member, Long couponId) {
		return createQuote(member, CHECK_IN, CHECK_OUT, couponId);
	}

	private ReservationResponseDto.Quote createQuote(
		Member member,
		LocalDate checkIn,
		LocalDate checkOut,
		Long couponId) {
		return ReservationResponseDto.Quote.from(quoteService.createQuote(new NewReservationQuote(
			accommodation.getId(),
			checkIn,
			checkOut,
			2,
			couponId), member.getId()));
	}

	private ReservationResponseDto.Ready checkout(
		ReservationResponseDto.Quote quote,
		String idempotencyKey,
		String requestMessage) {
		return ReservationResponseDto.Ready.from(checkoutService.checkout(
			checkoutRequest(quote, requestMessage).toCheckout(),
			guest.getId(),
			idempotencyKey));
	}

	private ReservationRequestDto.Checkout checkoutRequest(
		ReservationResponseDto.Quote quote,
		String requestMessage) {
		return new ReservationRequestDto.Checkout(quote.quoteUid(), requestMessage);
	}

	private ReservationQuote quote(UUID quoteUid) {
		return quoteRepository.findByQuoteUid(quoteUid).orElseThrow();
	}

	private MemberCoupon memberCoupon(Coupon coupon) {
		return memberCouponRepository.findByMemberIdAndCouponId(guest.getId(), coupon.getId())
			.orElseThrow();
	}

	private long checkoutRequestCount() {
		return jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM reservation_checkout_request WHERE endpoint = 'RESERVATION_CHECKOUT_V1'",
			Long.class);
	}

	private Long reservationId(String reservationUid) {
		return jdbcTemplate.queryForObject(
			"SELECT id FROM reservation WHERE reservation_uid = UUID_TO_BIN(?)",
			Long.class,
			reservationUid);
	}

	private void assertQuoteAndCheckoutRemainUnconsumed(UUID quoteUid) {
		assertThat(jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM reservation_quote "
				+ "WHERE quote_uid = UUID_TO_BIN(?) AND reservation_id IS NULL AND checked_out_at IS NULL",
			Long.class,
			quoteUid.toString())).isOne();
		assertThat(reservationRepository.count()).isZero();
		assertThat(historyRepository.count()).isZero();
		assertThat(checkoutRequestCount()).isZero();
	}

	private void clearRows() {
		jdbcTemplate.execute("DROP TRIGGER IF EXISTS reservation_quote_checkout_reject_history");
		jdbcTemplate.update("DELETE FROM reservation_checkout_request");
		quoteRepository.deleteAllInBatch();
		outboxRepository.deleteAllInBatch();
		historyRepository.deleteAllInBatch();
		memberCouponRepository.deleteAllInBatch();
		jdbcTemplate.update("DELETE FROM accommodation_inventory_day");
		reservationRepository.deleteAllInBatch();
		couponRepository.deleteAllInBatch();
		accommodationRepository.deleteAllInBatch();
		memberRepository.deleteAllInBatch();
		addressRepository.deleteAllInBatch();
		occupancyPolicyRepository.deleteAllInBatch();
	}

	private void await(CountDownLatch latch) {
		try {
			if (!latch.await(10, TimeUnit.SECONDS)) {
				throw new IllegalStateException("timed out waiting for test lock release");
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("interrupted while waiting for test lock release", exception);
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class QuoteFlowClockConfiguration {
		@Bean
		@Primary
		AdjustableClock reservationQuoteFlowClock() {
			return new AdjustableClock(NOW);
		}
	}

	static final class AdjustableClock extends Clock {
		private final AtomicReference<Instant> instant;

		private AdjustableClock(Instant instant) {
			this.instant = new AtomicReference<>(instant);
		}

		void set(Instant instant) {
			this.instant.set(instant);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return Clock.fixed(instant(), zone);
		}

		@Override
		public Instant instant() {
			return instant.get();
		}
	}
}
