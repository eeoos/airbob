package kr.kro.airbob.core.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import kr.kro.airbob.ContextTest;
import kr.kro.airbob.core.api.controller.v1.payment.request.PaymentRequestDto;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponseDto;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponseDto.Accepted;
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
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.domain.payment.PaymentOperation;
import kr.kro.airbob.core.domain.payment.PaymentOperationCommandService;
import kr.kro.airbob.core.domain.payment.PaymentOperationExecutionService;
import kr.kro.airbob.core.domain.payment.PaymentOperationQueryService;
import kr.kro.airbob.core.domain.payment.PaymentOperationStatus;
import kr.kro.airbob.core.domain.payment.PaymentTransactionType;
import kr.kro.airbob.core.domain.payment.TossPaymentsAdapter;
import kr.kro.airbob.core.domain.payment.gateway.PaymentGatewayResult;
import kr.kro.airbob.core.domain.payment.repository.PaymentOperationRepository;
import kr.kro.airbob.core.domain.payment.repository.PaymentTransactionRepository;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindow;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import kr.kro.airbob.core.domain.reservation.repository.ReservationHistoryRepository;
import kr.kro.airbob.core.domain.reservation.repository.ReservationQuoteRepository;
import kr.kro.airbob.core.domain.reservation.repository.ReservationRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.messaging.outbox.infrastructure.jpa.OutboxMessageRepository;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;

@Testcontainers
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@Import(ReservationHoldPaymentAttemptIntegrationTest.HoldClockConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("실제 MySQL 예약 hold 해제와 V1 결제 시도 경계")
@MockElasticsearchAndS3
class ReservationHoldPaymentAttemptIntegrationTest extends ContextTest {

	private static final Instant NOW = Instant.parse("2026-08-25T03:00:00Z");
	private static final String TIME_ZONE_ID = "Asia/Seoul";
	private static final LocalDate BOOKING_WINDOW_START = LocalDate.of(2026, 8, 25);
	private static final LocalDate FIRST_CHECK_IN = LocalDate.of(2026, 9, 10);
	private static final long NIGHTLY_PRICE = 120_000L;
	private static final long BLOCK_ASSERTION_MILLIS = 500L;
	private static final String FAILURE_TRIGGER = "reservation_attempt_reject_payment_operation";

	@Container
	private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.11")
		.withDatabaseName("airbobdb_reservation_hold_payment_attempt")
		.withCommand("--log-bin-trust-function-creators=1");

	@Container
	private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.2-alpine"))
		.withExposedPorts(6379);

	@DynamicPropertySource
	static void setProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
		registry.add("spring.datasource.username", MYSQL::getUsername);
		registry.add("spring.datasource.password", MYSQL::getPassword);
		registry.add("spring.flyway.url", MYSQL::getJdbcUrl);
		registry.add("spring.flyway.user", MYSQL::getUsername);
		registry.add("spring.flyway.password", MYSQL::getPassword);
		registry.add("spring.data.redis.host", REDIS::getHost);
		registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
	}

	@Autowired
	private AdjustableClock clock;
	@Autowired
	private ReservationQuoteService quoteService;
	@Autowired
	private ReservationCheckoutService checkoutService;
	@Autowired
	private ReservationHoldCommandService holdCommandService;
	@Autowired
	private ExpiredReservationCleanupService cleanupService;
	@Autowired
	private PaymentOperationCommandService paymentCommandService;
	@Autowired
	private PaymentOperationExecutionService paymentOperationExecutor;
	@Autowired
	private PaymentOperationQueryService paymentOperationQueryService;
	@Autowired
	private ReservationQuoteRepository quoteRepository;
	@Autowired
	private ReservationInventoryManager inventoryManager;
	@Autowired
	private ReservationRepository reservationRepository;
	@Autowired
	private ReservationHistoryRepository historyRepository;
	@Autowired
	private PaymentOperationRepository paymentOperationRepository;
	@Autowired
	private PaymentTransactionRepository paymentTransactionRepository;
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

	@MockitoBean
	private BookingWindowProvider bookingWindowProvider;
	@MockitoBean
	private TossPaymentsAdapter paymentGateway;

	private TransactionTemplate transactionTemplate;
	private Member guest;
	private Member outsider;
	private Accommodation accommodation;

	@BeforeEach
	void setUp() {
		clock.set(NOW);
		given(bookingWindowProvider.currentFor(TIME_ZONE_ID, NOW))
			.willReturn(BookingWindow.startingOn(BOOKING_WINDOW_START));
		transactionTemplate = new TransactionTemplate(transactionManager);
		clearRows();
		createFixture();
	}

	@AfterEach
	void tearDown() {
		jdbcTemplate.execute("DROP TRIGGER IF EXISTS " + FAILURE_TRIGGER);
		clearRows();
	}

	@Test
	@DisplayName("hold 해제가 먼저 커밋되면 대기하던 결제 승인은 상태 변경 없이 거절된다")
	void releaseCommitsFirst_confirmationIsRejected() throws Exception {
		Coupon coupon = issueFixedCoupon(30_000);
		ReservationResponseDto.Ready ready = createHold(0, coupon.getId(), "release-wins");
		ReservationResponseDto.PaymentAttemptReady attempt = beginAttempt(ready);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch releasePrepared = new CountDownLatch(1);
		CountDownLatch allowReleaseCommit = new CountDownLatch(1);

		try {
			Future<ReservationResponseDto.HoldRelease> release = executor
				.submit(() -> transactionTemplate.execute(status -> {
					ReservationResponseDto.HoldRelease response = ReservationResponseDto.HoldRelease
						.from(holdCommandService.releaseHold(
							ready.reservationUid(), guest.getId()));
					releasePrepared.countDown();
					awaitRelease(allowReleaseCommit);
					return response;
				}));
			awaitPrepared(releasePrepared, release);

			Future<Accepted> confirmation = executor
				.submit(() -> PaymentOperationResponseDto.Accepted.from(paymentCommandService
					.requestConfirmation(confirmRequest(attempt, "release-wins-key").toConfirmation(), guest.getId())));
			try {
				assertBlocked(confirmation);
			} finally {
				allowReleaseCommit.countDown();
			}

			assertThat(release.get(10, TimeUnit.SECONDS).releasedNow()).isTrue();
			assertFutureFailedWith(confirmation, ErrorType.CANNOT_CONFIRM_EXPIRED_RESERVATION);
		} finally {
			executor.shutdownNow();
			executor.awaitTermination(10, TimeUnit.SECONDS);
		}

		Reservation persisted = reservation(ready.reservationUid());
		assertThat(persisted.getStatus()).isEqualTo(ReservationStatus.EXPIRED);
		assertThat(persisted.getPaymentAttemptConsumedAt()).isNull();
		assertThat(paymentOperationRepository.count()).isZero();
		assertThat(outboxRepository.count()).isZero();
		assertThat(memberCoupon(coupon).isUsed()).isFalse();
		assertThat(expiredHistoryCount(persisted.getId())).isOne();
	}

	@Test
	@DisplayName("결제 승인이 먼저 커밋되면 대기하던 hold 해제는 거절된다")
	void confirmationCommitsFirst_releaseIsRejected() throws Exception {
		Coupon coupon = issueFixedCoupon(30_000);
		ReservationResponseDto.Ready ready = createHold(0, coupon.getId(), "confirmation-wins");
		ReservationResponseDto.PaymentAttemptReady attempt = beginAttempt(ready);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch confirmationPrepared = new CountDownLatch(1);
		CountDownLatch allowConfirmationCommit = new CountDownLatch(1);

		try {
			Future<Accepted> confirmation = executor.submit(() -> transactionTemplate.execute(status -> {
				Accepted accepted = PaymentOperationResponseDto.Accepted.from(paymentCommandService.requestConfirmation(
					confirmRequest(attempt, "confirmation-wins-key").toConfirmation(), guest.getId()));
				confirmationPrepared.countDown();
				awaitRelease(allowConfirmationCommit);
				return accepted;
			}));
			awaitPrepared(confirmationPrepared, confirmation);

			Future<ReservationResponseDto.HoldRelease> release = executor
				.submit(() -> ReservationResponseDto.HoldRelease
					.from(holdCommandService.releaseHold(ready.reservationUid(), guest.getId())));
			try {
				assertBlocked(release);
			} finally {
				allowConfirmationCommit.countDown();
			}

			assertThat(confirmation.get(10, TimeUnit.SECONDS).operationId()).isNotNull();
			assertFutureFailedWith(release, ErrorType.RESERVATION_HOLD_RELEASE_NOT_ALLOWED);
		} finally {
			executor.shutdownNow();
			executor.awaitTermination(10, TimeUnit.SECONDS);
		}

		Reservation persisted = reservation(ready.reservationUid());
		assertThat(persisted.getStatus()).isEqualTo(ReservationStatus.PAYMENT_PROCESSING);
		assertThat(persisted.getPaymentAttemptConsumedAt()).isEqualTo(NOW);
		assertThat(paymentOperationRepository.count()).isOne();
		assertThat(outboxRepository.count()).isOne();
		assertThat(memberCoupon(coupon).isUsed()).isTrue();
		assertThat(expiredHistoryCount(persisted.getId())).isZero();
	}

	@Test
	@DisplayName("만료 cleanup이 먼저 잠그면 hold 해제는 커밋 뒤 멱등 응답으로 수렴한다")
	void cleanupCommitsFirst_releaseReplaysExpiredState() throws Exception {
		Coupon coupon = issueFixedCoupon(30_000);
		ReservationResponseDto.Ready ready = createHold(0, coupon.getId(), "cleanup-wins");
		clock.set(ready.holdExpiresAt());
		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch cleanupPrepared = new CountDownLatch(1);
		CountDownLatch allowCleanupCommit = new CountDownLatch(1);

		try {
			Future<Integer> cleanup = executor.submit(() -> transactionTemplate.execute(status -> {
				int cleaned = cleanupService.cleanupExpiredPendingReservations();
				cleanupPrepared.countDown();
				awaitRelease(allowCleanupCommit);
				return cleaned;
			}));
			awaitPrepared(cleanupPrepared, cleanup);

			Future<ReservationResponseDto.HoldRelease> release = executor
				.submit(() -> ReservationResponseDto.HoldRelease
					.from(holdCommandService.releaseHold(ready.reservationUid(), guest.getId())));
			try {
				assertBlocked(release);
			} finally {
				allowCleanupCommit.countDown();
			}

			assertThat(cleanup.get(10, TimeUnit.SECONDS)).isOne();
			ReservationResponseDto.HoldRelease replayed = release.get(10, TimeUnit.SECONDS);
			assertThat(replayed.status()).isEqualTo(ReservationStatus.EXPIRED);
			assertThat(replayed.releasedNow()).isFalse();
		} finally {
			executor.shutdownNow();
			executor.awaitTermination(10, TimeUnit.SECONDS);
		}

		Reservation persisted = reservation(ready.reservationUid());
		assertThat(persisted.getStatus()).isEqualTo(ReservationStatus.EXPIRED);
		assertThat(memberCoupon(coupon).isUsed()).isFalse();
		assertThat(expiredHistoryCount(persisted.getId())).isOne();
	}

	@Test
	@DisplayName("동시 결제 시작 요청은 하나의 미소비 토큰으로 수렴한다")
	void concurrentBeginConvergesOnOneToken() throws InterruptedException {
		ReservationResponseDto.Ready ready = createHold(0, null, "concurrent-begin");
		int threadCount = 8;
		ExecutorService executor = Executors.newFixedThreadPool(threadCount);
		CountDownLatch prepared = new CountDownLatch(threadCount);
		CountDownLatch start = new CountDownLatch(1);
		CountDownLatch done = new CountDownLatch(threadCount);
		List<UUID> attemptIds = java.util.Collections.synchronizedList(new ArrayList<>());
		List<Throwable> failures = java.util.Collections.synchronizedList(new ArrayList<>());

		try {
			for (int index = 0; index < threadCount; index++) {
				executor.submit(() -> {
					try {
						prepared.countDown();
						start.await();
						attemptIds.add(beginAttempt(ready).paymentAttemptId());
					} catch (Throwable failure) {
						failures.add(failure);
					} finally {
						done.countDown();
					}
				});
			}

			assertThat(prepared.await(5, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();
		} finally {
			executor.shutdownNow();
			executor.awaitTermination(10, TimeUnit.SECONDS);
		}

		assertThat(failures).isEmpty();
		assertThat(attemptIds).hasSize(threadCount).containsOnly(attemptIds.getFirst());
		Reservation persisted = reservation(ready.reservationUid());
		assertThat(persisted.getPaymentAttemptUid()).isEqualTo(attemptIds.getFirst());
		assertThat(persisted.getPaymentAttemptStartedAt()).isEqualTo(NOW);
		assertThat(persisted.getPaymentAttemptConsumedAt()).isNull();
		assertThat(paymentOperationRepository.count()).isZero();
	}

	@Test
	@DisplayName("최초 결제 시작은 정확히 90초 남으면 허용하고 89.999초면 거절하며 hold를 연장하지 않는다")
	void beginHonorsExactCutoffWithoutExtendingHold() {
		ReservationResponseDto.Ready exactBoundary = createHold(0, null, "exact-boundary");
		ReservationResponseDto.Ready belowBoundary = createHold(7, null, "below-boundary");

		clock.set(exactBoundary.holdExpiresAt().minusSeconds(90));
		ReservationResponseDto.PaymentAttemptReady issued = beginAttempt(exactBoundary);

		assertThat(issued.holdExpiresAt()).isEqualTo(exactBoundary.holdExpiresAt());
		assertThat(issued.remainingSeconds()).isEqualTo(90L);
		assertThat(reservation(exactBoundary.reservationUid()).getExpiresAt())
			.isEqualTo(exactBoundary.holdExpiresAt());

		clock.set(belowBoundary.holdExpiresAt().minusSeconds(90).plusMillis(1));
		assertThatThrownBy(() -> beginAttempt(belowBoundary))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.RESERVATION_PAYMENT_ATTEMPT_TOO_LATE));

		Reservation rejected = reservation(belowBoundary.reservationUid());
		assertThat(rejected.getExpiresAt()).isEqualTo(belowBoundary.holdExpiresAt());
		assertThat(rejected.getPaymentAttemptUid()).isNull();
	}

	@Test
	@DisplayName("결제 승인 트랜잭션 롤백은 결제 시도 토큰 소비도 되돌려 같은 토큰으로 재시도할 수 있다")
	void confirmationRollbackLeavesAttemptReusable() {
		ReservationResponseDto.Ready ready = createHold(0, null, "confirm-rollback");
		ReservationResponseDto.PaymentAttemptReady attempt = beginAttempt(ready);
		PaymentRequestDto.Confirm request = confirmRequest(attempt, "rollback-payment-key");
		jdbcTemplate.execute("""
			CREATE TRIGGER reservation_attempt_reject_payment_operation
			BEFORE INSERT ON payment_operation
			FOR EACH ROW
			SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced payment operation failure'
			""");

		try {
			assertThatThrownBy(() -> PaymentOperationResponseDto.Accepted
				.from(paymentCommandService.requestConfirmation(request.toConfirmation(), guest.getId())))
				.isInstanceOf(DataAccessException.class);
		} finally {
			jdbcTemplate.execute("DROP TRIGGER IF EXISTS " + FAILURE_TRIGGER);
		}

		Reservation rolledBack = reservation(ready.reservationUid());
		assertThat(rolledBack.getStatus()).isEqualTo(ReservationStatus.PAYMENT_PENDING);
		assertThat(rolledBack.getPaymentAttemptUid()).isEqualTo(attempt.paymentAttemptId());
		assertThat(rolledBack.getPaymentAttemptConsumedAt()).isNull();
		assertThat(paymentOperationRepository.count()).isZero();
		assertThat(outboxRepository.count()).isZero();

		Accepted retried = PaymentOperationResponseDto.Accepted
			.from(paymentCommandService.requestConfirmation(request.toConfirmation(), guest.getId()));

		assertThat(retried.operationId()).isNotNull();
		Reservation succeeded = reservation(ready.reservationUid());
		assertThat(succeeded.getStatus()).isEqualTo(ReservationStatus.PAYMENT_PROCESSING);
		assertThat(succeeded.getPaymentAttemptConsumedAt()).isEqualTo(NOW);
		assertThat(paymentOperationRepository.count()).isOne();
		assertThat(outboxRepository.count()).isOne();
	}

	@Test
	@DisplayName("hold API는 다른 회원의 예약과 존재하지 않는 예약을 같은 not-found로 숨긴다")
	void holdCommandsDoNotRevealAnotherMembersReservation() {
		ReservationResponseDto.Ready ready = createHold(0, null, "privacy-hold");
		String unknownUid = UUID.randomUUID().toString();

		assertThatThrownBy(() -> ReservationResponseDto.HoldRelease
			.from(holdCommandService.releaseHold(ready.reservationUid(), outsider.getId())))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));
		assertThatThrownBy(
			() -> ReservationResponseDto.HoldRelease.from(holdCommandService.releaseHold(unknownUid, outsider.getId())))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));
		assertThatThrownBy(() -> ReservationResponseDto.PaymentAttemptReady
			.from(holdCommandService.beginPaymentAttempt(ready.reservationUid(), outsider.getId())))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));
		assertThatThrownBy(() -> ReservationResponseDto.PaymentAttemptReady
			.from(holdCommandService.beginPaymentAttempt(unknownUid, outsider.getId())))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));

		Reservation persisted = reservation(ready.reservationUid());
		assertThat(persisted.getStatus()).isEqualTo(ReservationStatus.PAYMENT_PENDING);
		assertThat(persisted.getPaymentAttemptUid()).isNull();
	}

	@Test
	@DisplayName("결제 최종 거절은 기존 hold와 쿠폰을 풀고 새 견적과 새 키로만 동일 조건의 hold를 다시 만든다")
	void definitiveDeclineReleasesOldHoldAndAllowsFreshCheckout() {
		Coupon coupon = issueFixedCoupon(30_000);
		ReservationRequestDto.Quote preservedQuoteRequest = new ReservationRequestDto.Quote(
			accommodation.getId(),
			FIRST_CHECK_IN,
			FIRST_CHECK_IN.plusDays(3),
			2,
			coupon.getId());
		String preservedRequestMessage = "유아용 침대를 준비해 주세요";
		String oldCheckoutKey = "declined-checkout-old";
		ReservationResponseDto.Quote oldQuote = createQuote(preservedQuoteRequest);
		ReservationResponseDto.Ready oldReady = checkout(
			oldQuote, oldCheckoutKey, preservedRequestMessage);
		DeclinedPayment declinedPayment = decline(oldReady, "declined-old-payment-key");

		Reservation oldReservation = reservation(oldReady.reservationUid());
		PaymentOperation declinedOperation = paymentOperationRepository
			.findByOperationUid(declinedPayment.accepted().operationId())
			.orElseThrow();
		PaymentOperationResponseDto.Detail polling = PaymentOperationResponseDto.Detail
			.from(paymentOperationQueryService.get(
				declinedPayment.accepted().operationId(), guest.getId()));
		MemberCoupon restoredCoupon = memberCoupon(coupon);

		assertThat(declinedOperation.getStatus()).isEqualTo(PaymentOperationStatus.DECLINED);
		assertThat(oldReservation.getStatus()).isEqualTo(ReservationStatus.EXPIRED);
		assertThat(expiredHistoryCount(oldReservation.getId())).isOne();
		assertThat(paymentTransactionRepository.findAll())
			.extracting(transaction -> transaction.getTransactionType())
			.containsExactly(PaymentTransactionType.FAIL);
		assertThat(restoredCoupon.isUsed()).isFalse();
		assertThat(restoredCoupon.getUsedAt()).isNull();
		assertThat(restoredCoupon.getReservationId()).isEqualTo(oldReservation.getId());
		assertThat(polling.status()).isEqualTo(PaymentOperationResponseDto.Status.FAILED);
		assertThat(polling.nextAction())
			.isEqualTo(PaymentOperationResponseDto.NextAction.START_NEW_CHECKOUT);
		assertThat(polling.retryAfterSeconds()).isNull();
		assertThat(polling.userFailureCode()).isEqualTo("PAYMENT_DECLINED");
		assertThat(polling.serverTime()).isEqualTo(NOW);

		long outboxCountAfterDecline = outboxRepository.count();
		Accepted confirmationReplay = PaymentOperationResponseDto.Accepted
			.from(paymentCommandService.requestConfirmation(
				declinedPayment.confirmRequest().toConfirmation(), guest.getId()));
		ReservationResponseDto.Ready checkoutReplay = checkout(
			oldQuote, oldCheckoutKey, preservedRequestMessage);

		assertThat(confirmationReplay.operationId())
			.isEqualTo(declinedPayment.accepted().operationId());
		assertThat(confirmationReplay.status()).isEqualTo(PaymentOperationResponseDto.Status.FAILED);
		assertThat(checkoutReplay.reservationUid()).isEqualTo(oldReady.reservationUid());
		assertThat(checkoutReplay.status()).isEqualTo(ReservationStatus.EXPIRED);
		assertThat(paymentOperationRepository.count()).isOne();
		assertThat(reservationRepository.count()).isOne();
		assertThat(outboxRepository.count()).isEqualTo(outboxCountAfterDecline);
		assertThatThrownBy(() -> ReservationResponseDto.PaymentAttemptReady.from(holdCommandService.beginPaymentAttempt(
			oldReady.reservationUid(), guest.getId())))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.RESERVATION_PAYMENT_ATTEMPT_NOT_ALLOWED));
		assertThatThrownBy(() -> checkout(
			oldQuote, "declined-checkout-another-fresh", preservedRequestMessage))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.RESERVATION_QUOTE_ALREADY_CHECKED_OUT));

		ReservationResponseDto.Quote freshQuote = createQuote(preservedQuoteRequest);
		assertThat(freshQuote.quoteUid()).isNotEqualTo(oldQuote.quoteUid());
		assertThat(freshQuote.accommodationId()).isEqualTo(preservedQuoteRequest.accommodationId());
		assertThat(freshQuote.checkIn()).isEqualTo(preservedQuoteRequest.checkInDate());
		assertThat(freshQuote.checkOut()).isEqualTo(preservedQuoteRequest.checkOutDate());
		assertThat(freshQuote.guestCount()).isEqualTo(preservedQuoteRequest.guestCount());
		assertThat(freshQuote.discountAmount()).isEqualTo(oldQuote.discountAmount());
		assertThat(freshQuote.amount()).isEqualTo(oldQuote.amount());
		assertThatThrownBy(() -> checkout(
			freshQuote, oldCheckoutKey, preservedRequestMessage))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.RESERVATION_CHECKOUT_IDEMPOTENCY_CONFLICT));

		ReservationResponseDto.Ready freshReady = checkout(
			freshQuote, "declined-checkout-fresh", preservedRequestMessage);
		Reservation freshReservation = reservation(freshReady.reservationUid());
		MemberCoupon reusedCoupon = memberCoupon(coupon);

		assertThat(freshReady.reservationUid()).isNotEqualTo(oldReady.reservationUid());
		assertThat(freshReady.status()).isEqualTo(ReservationStatus.PAYMENT_PENDING);
		assertThat(freshReady.checkIn()).isEqualTo(oldReady.checkIn());
		assertThat(freshReady.checkOut()).isEqualTo(oldReady.checkOut());
		assertThat(freshReady.guestCount()).isEqualTo(oldReady.guestCount());
		assertThat(freshReady.discountAmount()).isEqualTo(oldReady.discountAmount());
		assertThat(freshReady.amount()).isEqualTo(oldReady.amount());
		assertThat(freshReservation.getMessage()).isEqualTo(preservedRequestMessage);
		assertThat(reusedCoupon.isUsed()).isTrue();
		assertThat(reusedCoupon.getReservationId()).isEqualTo(freshReservation.getId());
		assertThat(reservation(oldReady.reservationUid()).getStatus())
			.isEqualTo(ReservationStatus.EXPIRED);
		assertThat(reservationRepository.count()).isEqualTo(2L);

		ReservationResponseDto.PaymentAttemptReady freshAttempt = beginAttempt(freshReady);
		PaymentRequestDto.Confirm oldTokenForFreshReservation = new PaymentRequestDto.Confirm(
			"fresh-payment-with-old-token",
			freshAttempt.orderId(),
			Math.toIntExact(freshAttempt.amount()),
			declinedPayment.attempt().paymentAttemptId());

		assertThat(freshAttempt.paymentAttemptId())
			.isNotEqualTo(declinedPayment.attempt().paymentAttemptId());
		assertThatThrownBy(() -> PaymentOperationResponseDto.Accepted.from(paymentCommandService.requestConfirmation(
			oldTokenForFreshReservation.toConfirmation(), guest.getId())))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.RESERVATION_PAYMENT_ATTEMPT_INVALID));
		assertThat(paymentOperationRepository.count()).isOne();
		Reservation unchangedFreshReservation = reservation(freshReady.reservationUid());
		assertThat(unchangedFreshReservation.getStatus())
			.isEqualTo(ReservationStatus.PAYMENT_PENDING);
		assertThat(unchangedFreshReservation.getPaymentAttemptUid())
			.isEqualTo(freshAttempt.paymentAttemptId());
		assertThat(unchangedFreshReservation.getPaymentAttemptConsumedAt()).isNull();
	}

	@Test
	@DisplayName("결제 거절 polling은 체크인 정확 시각과 그 이후에 새 checkout을 제안하지 않는다")
	void declinedPollingAtAndAfterCheckInReturnsNone() {
		ReservationResponseDto.Ready ready = createHold(0, null, "decline-poll-cutoff");
		DeclinedPayment declinedPayment = decline(ready, "decline-poll-cutoff-payment");
		Reservation declinedReservation = reservation(ready.reservationUid());
		long historyCount = historyRepository.count();
		long outboxCount = outboxRepository.count();

		clock.set(declinedReservation.getCheckInAt());
		PaymentOperationResponseDto.Detail atCheckIn = PaymentOperationResponseDto.Detail
			.from(paymentOperationQueryService.get(
				declinedPayment.accepted().operationId(), guest.getId()));
		clock.set(declinedReservation.getCheckInAt().plusNanos(1));
		PaymentOperationResponseDto.Detail afterCheckIn = PaymentOperationResponseDto.Detail
			.from(paymentOperationQueryService.get(
				declinedPayment.accepted().operationId(), guest.getId()));

		assertThat(atCheckIn.status()).isEqualTo(PaymentOperationResponseDto.Status.FAILED);
		assertThat(atCheckIn.nextAction()).isEqualTo(PaymentOperationResponseDto.NextAction.NONE);
		assertThat(afterCheckIn.status()).isEqualTo(PaymentOperationResponseDto.Status.FAILED);
		assertThat(afterCheckIn.nextAction()).isEqualTo(PaymentOperationResponseDto.NextAction.NONE);
		assertThat(reservation(ready.reservationUid()).getStatus())
			.isEqualTo(ReservationStatus.EXPIRED);
		assertThat(paymentOperationRepository.count()).isOne();
		assertThat(historyRepository.count()).isEqualTo(historyCount);
		assertThat(outboxRepository.count()).isEqualTo(outboxCount);
	}

	private void createFixture() {
		Member host = memberRepository.save(
			Member.builder().email("hold-host@test.com").nickname("hold-host").build());
		guest = memberRepository.save(
			Member.builder().email("hold-guest@test.com").nickname("hold-guest").build());
		outsider = memberRepository.save(
			Member.builder().email("hold-outsider@test.com").nickname("hold-outsider").build());
		accommodation = accommodationRepository.save(Accommodation.builder()
			.name("Hold flow accommodation")
			.basePrice(NIGHTLY_PRICE)
			.currency("KRW")
			.address(Address.builder().country("KR").build())
			.occupancyPolicy(OccupancyPolicy.builder().maxOccupancy(4).build())
			.member(host)
			.checkInTime(LocalTime.of(15, 0))
			.checkOutTime(LocalTime.of(11, 0))
			.timeZoneId(TIME_ZONE_ID)
			.status(AccommodationStatus.PUBLISHED)
			.build());
		inventoryManager.seed(
			accommodation.getId(), BOOKING_WINDOW_START, BOOKING_WINDOW_START.plusMonths(3));
	}

	private Coupon issueFixedCoupon(int discountAmount) {
		Coupon coupon = couponRepository.save(Coupon.builder()
			.name(discountAmount + "원 할인")
			.discountType(DiscountType.FIXED_AMOUNT)
			.discountValue(discountAmount)
			.issueStartAt(LocalDateTime.of(2025, 1, 1, 0, 0))
			.issueEndAt(LocalDateTime.of(2030, 1, 1, 0, 0))
			.usableFrom(LocalDateTime.of(2025, 1, 1, 0, 0))
			.usableUntil(LocalDateTime.of(2030, 1, 1, 0, 0))
			.isActive(true)
			.build());
		memberCouponRepository.save(MemberCoupon.issue(guest, coupon));
		return coupon;
	}

	private ReservationResponseDto.Ready createHold(int stayOffsetDays, Long couponId, String idempotencyKey) {
		LocalDate checkIn = FIRST_CHECK_IN.plusDays(stayOffsetDays);
		ReservationResponseDto.Quote quote = createQuote(new ReservationRequestDto.Quote(
			accommodation.getId(),
			checkIn,
			checkIn.plusDays(3),
			2,
			couponId));
		return checkout(quote, idempotencyKey, null);
	}

	private ReservationResponseDto.Quote createQuote(ReservationRequestDto.Quote request) {
		return ReservationResponseDto.Quote.from(quoteService.createQuote(request.toNewQuote(), guest.getId()));
	}

	private ReservationResponseDto.Ready checkout(
		ReservationResponseDto.Quote quote,
		String idempotencyKey,
		String requestMessage) {
		return ReservationResponseDto.Ready.from(checkoutService.checkout(
			new ReservationRequestDto.Checkout(quote.quoteUid(), requestMessage).toCheckout(),
			guest.getId(),
			idempotencyKey));
	}

	private ReservationResponseDto.PaymentAttemptReady beginAttempt(ReservationResponseDto.Ready ready) {
		return ReservationResponseDto.PaymentAttemptReady
			.from(holdCommandService.beginPaymentAttempt(ready.reservationUid(), guest.getId()));
	}

	private PaymentRequestDto.Confirm confirmRequest(
		ReservationResponseDto.PaymentAttemptReady attempt,
		String paymentKey) {
		return new PaymentRequestDto.Confirm(
			paymentKey,
			attempt.orderId(),
			Math.toIntExact(attempt.amount()),
			attempt.paymentAttemptId());
	}

	private DeclinedPayment decline(ReservationResponseDto.Ready ready, String paymentKey) {
		ReservationResponseDto.PaymentAttemptReady attempt = beginAttempt(ready);
		PaymentRequestDto.Confirm confirmRequest = confirmRequest(attempt, paymentKey);
		Accepted accepted = PaymentOperationResponseDto.Accepted
			.from(paymentCommandService.requestConfirmation(confirmRequest.toConfirmation(), guest.getId()));
		PaymentOperation queued = paymentOperationRepository.findByOperationUid(accepted.operationId())
			.orElseThrow();
		given(paymentGateway.confirm(any())).willReturn(new PaymentGatewayResult.Declined(
			"REJECT_CARD_PAYMENT", "issuer declined"));

		paymentOperationExecutor.execute(accepted.operationId(), queued.getDispatchGeneration());

		return new DeclinedPayment(accepted, attempt, confirmRequest);
	}

	private Reservation reservation(String reservationUid) {
		return reservationRepository.findByReservationUid(UUID.fromString(reservationUid)).orElseThrow();
	}

	private MemberCoupon memberCoupon(Coupon coupon) {
		return memberCouponRepository.findByMemberIdAndCouponId(guest.getId(), coupon.getId())
			.orElseThrow();
	}

	private long expiredHistoryCount(Long reservationId) {
		return jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM reservation_history WHERE reservation_id = ? AND status = 'EXPIRED'",
			Long.class,
			reservationId);
	}

	private void clearRows() {
		jdbcTemplate.execute("DROP TRIGGER IF EXISTS " + FAILURE_TRIGGER);
		jdbcTemplate.update("DELETE FROM payment_operation_resolution");
		jdbcTemplate.update("DELETE FROM payment_transaction");
		jdbcTemplate.update("DELETE FROM payment");
		outboxRepository.deleteAllInBatch();
		paymentOperationRepository.deleteAllInBatch();
		jdbcTemplate.update("DELETE FROM reservation_checkout_request");
		quoteRepository.deleteAllInBatch();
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

	private void assertBlocked(Future<?> future) {
		assertThatThrownBy(() -> future.get(BLOCK_ASSERTION_MILLIS, TimeUnit.MILLISECONDS))
			.isInstanceOf(TimeoutException.class);
	}

	private void awaitPrepared(CountDownLatch prepared, Future<?> worker) throws Exception {
		if (!prepared.await(10, TimeUnit.SECONDS)) {
			if (worker.isDone()) {
				worker.get(1, TimeUnit.SECONDS);
			}
			throw new AssertionError("transaction did not reach the prepared state");
		}
	}

	private void assertFutureFailedWith(Future<?> future, ErrorType expected) {
		assertThatThrownBy(() -> future.get(10, TimeUnit.SECONDS))
			.isInstanceOf(ExecutionException.class)
			.cause()
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(expected));
	}

	private void awaitRelease(CountDownLatch release) {
		try {
			if (!release.await(10, TimeUnit.SECONDS)) {
				throw new IllegalStateException("timed out waiting to release transaction");
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("transaction wait interrupted", exception);
		}
	}

	private record DeclinedPayment(
		Accepted accepted,
		ReservationResponseDto.PaymentAttemptReady attempt,
		PaymentRequestDto.Confirm confirmRequest) {
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class HoldClockConfiguration {
		@Bean
		@Primary
		AdjustableClock reservationHoldClock() {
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
