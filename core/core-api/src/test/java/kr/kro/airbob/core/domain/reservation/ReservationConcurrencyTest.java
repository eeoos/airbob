package kr.kro.airbob.core.domain.reservation;

import static kr.kro.airbob.core.domain.reservation.ReservationCheckoutTestDriver.createPendingReservation;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.BDDMockito.given;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import kr.kro.airbob.ContextTest;
import kr.kro.airbob.core.api.controller.v1.payment.request.PaymentRequestDto;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponseDto;
import kr.kro.airbob.core.api.controller.v1.reservation.request.ReservationRequestDto;
import kr.kro.airbob.core.api.controller.v1.reservation.response.ReservationResponseDto;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.Address;
import kr.kro.airbob.core.domain.accommodation.OccupancyPolicy;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.accommodation.repository.AddressRepository;
import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponTimeProvider;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.MemberCoupon;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.domain.payment.Payment;
import kr.kro.airbob.core.domain.payment.PaymentCancellation;
import kr.kro.airbob.core.domain.payment.PaymentCancellationCommandService;
import kr.kro.airbob.core.domain.payment.PaymentMethod;
import kr.kro.airbob.core.domain.payment.PaymentOperationCommandService;
import kr.kro.airbob.core.domain.payment.PaymentOperationType;
import kr.kro.airbob.core.domain.payment.PaymentStatus;
import kr.kro.airbob.core.domain.payment.repository.PaymentOperationRepository;
import kr.kro.airbob.core.domain.payment.repository.PaymentRepository;
import kr.kro.airbob.core.domain.payment.repository.PaymentTransactionRepository;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindow;
import kr.kro.airbob.core.domain.reservation.repository.ReservationHistoryRepository;
import kr.kro.airbob.core.domain.reservation.repository.ReservationRepository;
import kr.kro.airbob.core.domain.search.messaging.event.AccommodationSearchRefreshRequestedV1;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.messaging.outbox.infrastructure.jpa.OutboxMessageRepository;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;

@Testcontainers
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@Import(ReservationConcurrencyTest.FixedClockConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@MockElasticsearchAndS3
class ReservationConcurrencyTest extends ContextTest {

	private static final int THREAD_COUNT = 50;
	private static final int SAME_DATE_REQUEST_COUNT = 300;
	private static final String TIME_ZONE_ID = "Asia/Seoul";
	private static final LocalDate WINDOW_START = LocalDate.of(2026, 8, 12);
	private static final BookingWindow BOOKING_WINDOW = BookingWindow.startingOn(WINDOW_START);
	private static final Instant NOW = Instant.parse("2026-08-12T00:00:00Z");
	private static final LocalDateTime COUPON_NOW = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);

	@Autowired
	private PaymentCancellationCommandService cancellationCommandService;
	@Autowired
	private ReservationHoldCommandService reservationHoldCommandService;
	@Autowired
	private ReservationQuoteService quoteService;
	@Autowired
	private ReservationCheckoutService checkoutService;
	@Autowired
	private ReservationRepository reservationRepository;
	@Autowired
	private MemberRepository memberRepository;
	@Autowired
	private AccommodationRepository accommodationRepository;
	@Autowired
	private AddressRepository addressRepository;
	@Autowired
	private ReservationHistoryRepository historyRepository;
	@Autowired
	private PaymentOperationCommandService paymentOperationCommandService;
	@Autowired
	private PaymentCancellationCommandService paymentCancellationCommandService;
	@Autowired
	private PaymentOperationRepository paymentOperationRepository;
	@Autowired
	private PaymentRepository paymentRepository;
	@Autowired
	private PaymentTransactionRepository paymentTransactionRepository;
	@Autowired
	private OutboxMessageRepository outboxRepository;
	@Autowired
	private CouponRepository couponRepository;
	@Autowired
	private MemberCouponRepository memberCouponRepository;
	@Autowired
	private ExpiredReservationCleanupService cleanupService;
	@Autowired
	private ReservationInventoryManager inventoryManager;
	@Autowired
	private JdbcTemplate jdbcTemplate;

	@MockitoBean
	private CouponTimeProvider couponTimeProvider;

	@Container
	private static final MySQLContainer<?> mysqlContainer = new MySQLContainer<>("mysql:8.4.11")
		.withDatabaseName("airbobdb_test")
		.withCommand("--log-bin-trust-function-creators=1");

	@Container
	private static final GenericContainer<?> redisContainer = new GenericContainer<>(
		DockerImageName.parse("redis:7.2-alpine"))
		.withExposedPorts(6379);

	@DynamicPropertySource
	static void setProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", mysqlContainer::getJdbcUrl);
		registry.add("spring.datasource.username", mysqlContainer::getUsername);
		registry.add("spring.datasource.password", mysqlContainer::getPassword);
		registry.add("spring.flyway.url", mysqlContainer::getJdbcUrl);
		registry.add("spring.flyway.user", mysqlContainer::getUsername);
		registry.add("spring.flyway.password", mysqlContainer::getPassword);
		registry.add("spring.data.redis.host", redisContainer::getHost);
		registry.add("spring.data.redis.port", () -> redisContainer.getMappedPort(6379).toString());
	}

	private Accommodation accommodation;
	private List<Member> guests;

	@BeforeEach
	void setUp() {
		given(couponTimeProvider.now()).willReturn(COUPON_NOW);
		jdbcTemplate.update("DELETE FROM reservation_checkout_request");
		jdbcTemplate.update("DELETE FROM reservation_quote");
		outboxRepository.deleteAllInBatch();
		paymentTransactionRepository.deleteAllInBatch();
		paymentRepository.deleteAllInBatch();
		paymentOperationRepository.deleteAllInBatch();
		historyRepository.deleteAllInBatch();
		memberCouponRepository.deleteAllInBatch();
		jdbcTemplate.update("DELETE FROM accommodation_inventory_day");
		reservationRepository.deleteAllInBatch();
		couponRepository.deleteAllInBatch();
		accommodationRepository.deleteAllInBatch();
		memberRepository.deleteAllInBatch();
		addressRepository.deleteAllInBatch();

		Member host = memberRepository.save(Member.builder().email("host@test.com").nickname("Host").build());

		accommodation = accommodationRepository.save(Accommodation.builder()
			.name("Test Accommodation")
			.basePrice(100000L)
			.address(Address.builder().country("KR").build())
			.occupancyPolicy(OccupancyPolicy.builder().maxOccupancy(2).build())
			.member(host)
			.checkInTime(LocalTime.of(15, 0))
			.checkOutTime(LocalTime.of(11, 0))
			.timeZoneId(TIME_ZONE_ID)
			.status(AccommodationStatus.PUBLISHED)
			.build());
		seedInventory(accommodation);

		guests = new ArrayList<>();
		for (int i = 1; i <= THREAD_COUNT; i++) {
			guests.add(memberRepository.save(
				Member.builder().email("guest" + i + "@test.com").nickname("guest" + i).build()));
		}
	}

	@AfterEach
	void tearDown() {
		jdbcTemplate.update("DELETE FROM reservation_checkout_request");
		jdbcTemplate.update("DELETE FROM reservation_quote");
		outboxRepository.deleteAllInBatch();
		paymentTransactionRepository.deleteAllInBatch();
		paymentRepository.deleteAllInBatch();
		paymentOperationRepository.deleteAllInBatch();
		historyRepository.deleteAllInBatch();
		memberCouponRepository.deleteAllInBatch();
		jdbcTemplate.update("DELETE FROM accommodation_inventory_day");
		reservationRepository.deleteAllInBatch();
		couponRepository.deleteAllInBatch();
		accommodationRepository.deleteAllInBatch();
		memberRepository.deleteAllInBatch();
		addressRepository.deleteAllInBatch();
	}

	@Test
	@DisplayName("최대 정원을 초과하면 예약과 이벤트가 남지 않는다")
	void occupancyLimitIsEnforcedByTheAuthoritativeTransaction() {
		LocalDate checkIn = WINDOW_START.plusDays(30);

		assertThatThrownBy(() -> createPendingReservation(checkoutService,
			new ReservationCreateCommand(accommodation.getId(), checkIn, checkIn.plusDays(2), 3),
			guests.getFirst().getId(),
			"occupancy limit"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_OCCUPANCY_EXCEEDED));

		assertThat(reservationRepository.count()).isZero();
		assertThat(outboxRepository.count()).isZero();
	}

	@Test
	@DisplayName("전액 할인 예약은 PG 없이 확정되고 취소도 로컬에서 쿠폰과 재고를 복원한다")
	void complimentaryReservationCompletesWithoutPaymentGateway() {
		Member guest = guests.getFirst();
		Coupon coupon = issueFixedCoupon(guest, 200_000);
		LocalDate checkIn = WINDOW_START.plusDays(30);

		Reservation confirmed = createPendingReservation(checkoutService,
			new ReservationCreateCommand(
				accommodation.getId(), checkIn, checkIn.plusDays(2), 2, coupon.getId()),
			guest.getId(),
			"complimentary flow");

		assertThat(confirmed.getTotalPrice()).isZero();
		assertThat(confirmed.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
		assertThat(confirmed.requiresPayment()).isFalse();
		assertThat(paymentOperationRepository.count()).isZero();
		assertThat(memberCoupon(guest, coupon).isUsed()).isTrue();
		assertThat(outboxRepository.findAll()).extracting(row -> row.getEventType())
			.containsExactly(
				AccommodationSearchRefreshRequestedV1.DESCRIPTOR.eventType());

		PaymentOperationResponseDto.Cancellation.from(cancellationCommandService.requestCancellation(
			confirmed.getReservationUid().toString(), new PaymentCancellation("0원 예약 취소", null), guest.getId()));

		Reservation cancelled = reservationRepository.findByReservationUid(confirmed.getReservationUid()).orElseThrow();
		assertThat(cancelled.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
		assertThat(memberCoupon(guest, coupon).isUsed()).isFalse();
		assertThat(outboxRepository.findAll()).extracting(row -> row.getEventType())
			.doesNotContain("RESERVATION_CANCELLATION_REQUESTED");
	}

	@Test
	@DisplayName("0원 예약 취소의 후속 outbox 실패는 예약·쿠폰·날짜 inventory 해제를 모두 롤백한다")
	void complimentaryCancellationFailureRollsBackInventoryRelease() {
		Member guest = guests.getFirst();
		Coupon coupon = issueFixedCoupon(guest, 200_000);
		LocalDate checkIn = WINDOW_START.plusDays(30);
		Reservation confirmed = createPendingReservation(checkoutService,
			new ReservationCreateCommand(
				accommodation.getId(), checkIn, checkIn.plusDays(2), 2, coupon.getId()),
			guest.getId(),
			"complimentary cancel rollback");
		long historyCount = historyRepository.count();
		outboxRepository.deleteAllInBatch();
		jdbcTemplate.execute("""
			CREATE TRIGGER reservation_complimentary_cancel_reject_outbox
			BEFORE INSERT ON outbox
			FOR EACH ROW
			SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced complimentary cancel outbox failure'
			""");

		try {
			assertThatThrownBy(
				() -> PaymentOperationResponseDto.Cancellation.from(cancellationCommandService.requestCancellation(
					confirmed.getReservationUid().toString(),
					new PaymentCancellation("0원 취소 롤백", null),
					guest.getId())))
				.isInstanceOf(DataAccessException.class);
		} finally {
			jdbcTemplate.execute(
				"DROP TRIGGER IF EXISTS reservation_complimentary_cancel_reject_outbox");
		}

		assertThat(reservationRepository.findById(confirmed.getId()).orElseThrow().getStatus())
			.isEqualTo(ReservationStatus.CONFIRMED);
		assertThat(memberCoupon(guest, coupon).isUsed()).isTrue();
		assertThat(historyRepository.count()).isEqualTo(historyCount);
		assertThat(outboxRepository.count()).isZero();
		assertThat(jdbcTemplate.queryForMap("""
			SELECT state, reservation_id, hold_expires_at
			FROM accommodation_inventory_day
			WHERE accommodation_id = ? AND stay_date = ?
			""", accommodation.getId(), checkIn))
			.containsEntry("state", "OCCUPIED")
			.containsEntry("reservation_id", confirmed.getId())
			.containsEntry("hold_expires_at", null);
	}

	@Test
	@DisplayName("결제 대기 만료 배치는 사용한 쿠폰을 함께 복원한다")
	void expiredPendingReservationRestoresCoupon() {
		Member guest = guests.getFirst();
		Coupon coupon = issueFixedCoupon(guest, 50_000);
		LocalDate checkIn = WINDOW_START.plusDays(30);
		Reservation pending = createPendingReservation(checkoutService,
			new ReservationCreateCommand(
				accommodation.getId(), checkIn, checkIn.plusDays(2), 2, coupon.getId()),
			guest.getId(),
			"expiry coupon restore");
		assertThat(memberCoupon(guest, coupon).isUsed()).isTrue();
		jdbcTemplate.update(
			"UPDATE reservation SET expires_at = ? WHERE id = ?",
			Timestamp.from(NOW.minusSeconds(5)),
			pending.getId());

		assertThat(cleanupService.cleanupExpiredPendingReservations()).isEqualTo(1);

		assertThat(reservationRepository.findById(pending.getId()).orElseThrow().getStatus())
			.isEqualTo(ReservationStatus.EXPIRED);
		assertThat(memberCoupon(guest, coupon).isUsed()).isFalse();
	}

	@Test
	@DisplayName("만료 이력 저장이 실패하면 예약 만료와 쿠폰 복원을 함께 롤백한다")
	void expirationFailureRollsBackCouponRestoration() {
		Member guest = guests.getFirst();
		Coupon coupon = issueFixedCoupon(guest, 50_000);
		LocalDate checkIn = WINDOW_START.plusDays(30);
		Reservation pending = createPendingReservation(checkoutService,
			new ReservationCreateCommand(
				accommodation.getId(), checkIn, checkIn.plusDays(2), 2, coupon.getId()),
			guest.getId(),
			"expiry rollback");
		jdbcTemplate.update(
			"UPDATE reservation SET expires_at = ? WHERE id = ?",
			Timestamp.from(NOW.minusSeconds(5)),
			pending.getId());
		jdbcTemplate.execute("""
			CREATE TRIGGER reservation_expiration_reject_history
			BEFORE INSERT ON reservation_history
			FOR EACH ROW
			SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced history failure'
			""");

		try {
			assertThatThrownBy(cleanupService::cleanupExpiredPendingReservations)
				.isInstanceOf(DataAccessException.class);
		} finally {
			jdbcTemplate.execute("DROP TRIGGER IF EXISTS reservation_expiration_reject_history");
		}

		assertThat(reservationRepository.findById(pending.getId()).orElseThrow().getStatus())
			.isEqualTo(ReservationStatus.PAYMENT_PENDING);
		assertThat(memberCoupon(guest, coupon).isUsed()).isTrue();
	}

	private Coupon issueFixedCoupon(Member member, int discountAmount) {
		LocalDateTime now = COUPON_NOW;
		Coupon coupon = couponRepository.save(Coupon.builder()
			.name(discountAmount + "원 할인")
			.discountType(DiscountType.FIXED_AMOUNT)
			.discountValue(discountAmount)
			.issueStartAt(now.minusDays(1))
			.issueEndAt(now.plusDays(1))
			.usableFrom(now.minusDays(1))
			.usableUntil(now.plusDays(1))
			.isActive(true)
			.build());
		memberCouponRepository.save(MemberCoupon.issue(member, coupon));
		return coupon;
	}

	private MemberCoupon memberCoupon(Member member, Coupon coupon) {
		return memberCouponRepository.findByMemberIdAndCouponId(member.getId(), coupon.getId()).orElseThrow();
	}

	@Test
	@DisplayName("같은 결제 승인 요청이 동시에 도착해도 하나의 결제 작업과 이벤트를 공유한다")
	void concurrentPaymentApprovalClaimsOnce() throws InterruptedException {
		LocalDate checkInDate = WINDOW_START.plusDays(30);
		Reservation pendingReservation = createPendingReservation(checkoutService,
			new ReservationCreateCommand(
				accommodation.getId(), checkInDate, checkInDate.plusDays(2), 2),
			guests.getFirst().getId(),
			"결제 승인 선점 동시성 테스트");
		var paymentAttempt = ReservationResponseDto.PaymentAttemptReady
			.from(reservationHoldCommandService.beginPaymentAttempt(
				pendingReservation.getReservationUid().toString(), guests.getFirst().getId()));
		outboxRepository.deleteAllInBatch();

		PaymentRequestDto.Confirm request = new PaymentRequestDto.Confirm(
			"payment-key",
			pendingReservation.getReservationUid().toString(),
			pendingReservation.getTotalPrice().intValue(),
			paymentAttempt.paymentAttemptId());
		ExecutorService executorService = Executors.newFixedThreadPool(2);
		CountDownLatch readyLatch = new CountDownLatch(2);
		CountDownLatch startLatch = new CountDownLatch(1);
		CountDownLatch doneLatch = new CountDownLatch(2);
		List<Throwable> unexpectedFailures = java.util.Collections.synchronizedList(new ArrayList<>());
		List<UUID> returnedOperationUids = java.util.Collections.synchronizedList(new ArrayList<>());

		for (int i = 0; i < 2; i++) {
			executorService.submit(() -> {
				try {
					readyLatch.countDown();
					startLatch.await();
					returnedOperationUids.add(paymentOperationCommandService
						.requestConfirmation(request.toConfirmation(), guests.getFirst().getId()).operationUid());
				} catch (Exception e) {
					unexpectedFailures.add(e);
				} finally {
					doneLatch.countDown();
				}
			});
		}

		readyLatch.await();
		startLatch.countDown();
		doneLatch.await();
		executorService.shutdown();

		Reservation reloadedReservation = reservationRepository
			.findByReservationUid(pendingReservation.getReservationUid())
			.orElseThrow();

		assertThat(unexpectedFailures).isEmpty();
		assertThat(returnedOperationUids).hasSize(2).containsOnly(returnedOperationUids.getFirst());
		assertThat(paymentOperationRepository.count()).isEqualTo(1);
		assertThat(outboxRepository.findAll().stream()
			.filter(row -> "PAYMENT_OPERATION_EXECUTION_REQUESTED".equals(row.getEventType())))
			.hasSize(1);
		assertThat(reloadedReservation.getStatus()).isEqualTo(ReservationStatus.PAYMENT_PROCESSING);
	}

	@Test
	@DisplayName("동일한 전액 취소 명령이 동시에 도착해도 하나의 취소 작업과 이벤트를 공유한다")
	void concurrentPaymentCancellationReturnsTheSameOperation() throws InterruptedException {
		Member guest = guests.getFirst();
		LocalDate checkInDate = WINDOW_START.plusDays(30);
		Reservation reservation = createPendingReservation(checkoutService,
			new ReservationCreateCommand(
				accommodation.getId(), checkInDate, checkInDate.plusDays(2), 2),
			guest.getId(),
			"결제 취소 동시성 테스트");
		jdbcTemplate.update(
			"UPDATE reservation SET status = 'CONFIRMED' WHERE id = ?", reservation.getId());
		jdbcTemplate.update("""
			UPDATE accommodation_inventory_day
			SET state = 'OCCUPIED', hold_expires_at = NULL
			WHERE reservation_id = ?
			""", reservation.getId());
		paymentRepository.saveAndFlush(Payment.builder()
			.paymentKey("paid-cancellation-key")
			.orderId(reservation.getReservationUid().toString())
			.amount(reservation.getTotalPrice())
			.balanceAmount(reservation.getTotalPrice())
			.method(PaymentMethod.CARD)
			.approvedAt(NOW)
			.reservation(reservation)
			.status(PaymentStatus.DONE)
			.build());
		outboxRepository.deleteAllInBatch();

		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch start = new CountDownLatch(1);
		CountDownLatch done = new CountDownLatch(2);
		List<UUID> operationUids = java.util.Collections.synchronizedList(new ArrayList<>());
		AtomicInteger failures = new AtomicInteger();
		PaymentRequestDto.Cancel request = new PaymentRequestDto.Cancel(
			"동일 전액 취소", reservation.getTotalPrice());

		for (int index = 0; index < 2; index++) {
			executor.submit(() -> {
				try {
					ready.countDown();
					start.await();
					operationUids.add(PaymentOperationResponseDto.Cancellation
						.from(paymentCancellationCommandService.requestCancellation(
							reservation.getReservationUid().toString(), request.toCancellation(), guest.getId()))
						.operationId());
				} catch (Exception exception) {
					failures.incrementAndGet();
				} finally {
					done.countDown();
				}
			});
		}

		assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
		start.countDown();
		assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
		executor.shutdownNow();
		assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

		assertThat(failures.get()).isZero();
		assertThat(operationUids).hasSize(2).containsOnly(operationUids.getFirst());
		assertThat(paymentOperationRepository.findAll())
			.filteredOn(operation -> operation.getOperationType() == PaymentOperationType.CANCEL)
			.hasSize(1);
		assertThat(outboxRepository.findAll())
			.filteredOn(row -> "PAYMENT_OPERATION_EXECUTION_REQUESTED".equals(row.getEventType()))
			.hasSize(1);
		assertThat(reservationRepository.findById(reservation.getId()).orElseThrow().getStatus())
			.isEqualTo(ReservationStatus.CANCELLATION_PENDING);
	}

	@Test
	@DisplayName("동일 날짜 300개 checkout은 성공 1건, 중복 예약 0건으로 제한된다")
	void reservationConcurrencyTest() throws InterruptedException {
		// given
		ExecutorService executorService = Executors.newFixedThreadPool(SAME_DATE_REQUEST_COUNT);
		CountDownLatch readyLatch = new CountDownLatch(SAME_DATE_REQUEST_COUNT);
		CountDownLatch startLatch = new CountDownLatch(1);
		CountDownLatch doneLatch = new CountDownLatch(SAME_DATE_REQUEST_COUNT);

		AtomicInteger successCount = new AtomicInteger(0);
		AtomicInteger expectedFailCount = new AtomicInteger(0);
		AtomicInteger unexpectedFailCount = new AtomicInteger(0);

		LocalDate checkInDate = WINDOW_START.plusDays(30);
		LocalDate checkOutDate = checkInDate.plusDays(2);
		List<ReservationRequestDto.Checkout> checkoutRequests = new ArrayList<>();
		for (int i = 0; i < SAME_DATE_REQUEST_COUNT; i++) {
			Member guest = guests.get(i % guests.size());
			var quote = ReservationResponseDto.Quote.from(quoteService.createQuote(new NewReservationQuote(
				accommodation.getId(), checkInDate, checkOutDate, 2, null), guest.getId()));
			checkoutRequests.add(new ReservationRequestDto.Checkout(quote.quoteUid(), null));
		}

		// when
		for (int i = 0; i < SAME_DATE_REQUEST_COUNT; i++) {
			final Member guest = guests.get(i % guests.size());
			final ReservationRequestDto.Checkout request = checkoutRequests.get(i);
			final String idempotencyKey = "inventory-contention-" + i;
			executorService.submit(() -> {
				try {
					readyLatch.countDown();
					startLatch.await();

					ReservationResponseDto.Ready.from(checkoutService.checkout(
						request.toCheckout(), guest.getId(), idempotencyKey));
					successCount.incrementAndGet();

				} catch (CoreException e) {
					if (isExpectedContention(e)) {
						expectedFailCount.incrementAndGet();
					} else {
						unexpectedFailCount.incrementAndGet();
						System.err.println("Unexpected: " + e.getErrorType() + " - " + e.getMessage());
					}
				} catch (Exception e) {
					unexpectedFailCount.incrementAndGet();
					System.err.println("Unexpected: " + e.getClass().getSimpleName() + " - " + e.getMessage());
				} finally {
					doneLatch.countDown();
				}
			});
		}

		try {
			assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
			startLatch.countDown();
			assertThat(doneLatch.await(60, TimeUnit.SECONDS))
				.as("모든 동시 요청은 hang 없이 종료되어야 한다.")
				.isTrue();
		} finally {
			startLatch.countDown();
			executorService.shutdownNow();
			assertThat(executorService.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
		}
		// then
		long reservationCount = reservationRepository.count();

		System.out.println("======================================");
		System.out.println("동시성 테스트 결과");
		System.out.println("총 시도: " + SAME_DATE_REQUEST_COUNT);
		System.out.println("예약 성공: " + successCount.get());
		System.out.println("예상된 실패: " + expectedFailCount.get());
		System.out.println("예상치 못한 실패: " + unexpectedFailCount.get());
		System.out.println("DB 예약 수: " + reservationCount);
		System.out.println("======================================");

		assertThat(unexpectedFailCount.get()).as("예상치 못한 예외가 발생하면 안 된다.").isZero();
		assertThat(successCount.get()).as("오직 하나의 예약만 성공해야 한다.").isEqualTo(1);
		assertThat(expectedFailCount.get()).as("나머지는 점유 충돌 또는 NOWAIT 경합으로 종료되어야 한다.")
			.isEqualTo(SAME_DATE_REQUEST_COUNT - 1);
		assertThat(successCount.get() + expectedFailCount.get()).as("모든 요청이 처리되어야 한다.")
			.isEqualTo(SAME_DATE_REQUEST_COUNT);
		assertThat(reservationCount).as("DB에도 오직 하나의 예약만 기록되어야 한다.").isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("""
			SELECT COUNT(DISTINCT reservation_id)
			FROM accommodation_inventory_day
			WHERE accommodation_id = ?
			  AND stay_date >= ?
			  AND stay_date < ?
			  AND state = 'HOLD'
			""", Long.class, accommodation.getId(), checkInDate, checkOutDate))
			.as("동일 날짜 inventory owner도 하나여야 한다.")
			.isOne();
	}

	@Test
	@DisplayName("서비스 계층을 우회해도 DB 권위 트랜잭션이 중복 예약을 막는다")
	void authoritativeTransactionPreventsDuplicateReservations() throws InterruptedException {
		// given
		int threadCount = 10;
		ExecutorService executorService = Executors.newFixedThreadPool(threadCount);
		CountDownLatch readyLatch = new CountDownLatch(threadCount);
		CountDownLatch startLatch = new CountDownLatch(1);
		CountDownLatch doneLatch = new CountDownLatch(threadCount);

		AtomicInteger successCount = new AtomicInteger(0);
		AtomicInteger expectedFailCount = new AtomicInteger(0);
		AtomicInteger unexpectedFailCount = new AtomicInteger(0);

		LocalDate checkInDate = WINDOW_START.plusDays(30);
		LocalDate checkOutDate = checkInDate.plusDays(2);

		ReservationCreateCommand request = new ReservationCreateCommand(
			accommodation.getId(),
			checkInDate,
			checkOutDate,
			2);

		// when - 외부 서비스 계층을 우회하고 권위 트랜잭션을 직접 호출
		for (int i = 0; i < threadCount; i++) {
			final Member guest = guests.get(i);
			executorService.submit(() -> {
				try {
					readyLatch.countDown();
					startLatch.await();

					createPendingReservation(checkoutService,
						request, guest.getId(), "DB 권위 트랜잭션 테스트");
					successCount.incrementAndGet();
				} catch (CoreException e) {
					if (isExpectedContention(e)) {
						expectedFailCount.incrementAndGet();
					} else {
						unexpectedFailCount.incrementAndGet();
						System.err.println("Unexpected: " + e.getErrorType() + " - " + e.getMessage());
					}
				} catch (Exception e) {
					unexpectedFailCount.incrementAndGet();
				} finally {
					doneLatch.countDown();
				}
			});
		}

		readyLatch.await();
		startLatch.countDown();
		doneLatch.await();
		executorService.shutdown();

		// then
		long reservationCount = reservationRepository.count();

		System.out.println("======================================");
		System.out.println("[DB 권위 트랜잭션] 중복 예약 방지 테스트");
		System.out.println("총 시도: " + threadCount);
		System.out.println("예약 성공: " + successCount.get());
		System.out.println("예상된 실패: " + expectedFailCount.get());
		System.out.println("예상치 못한 실패: " + unexpectedFailCount.get());
		System.out.println("DB 예약 수: " + reservationCount);
		System.out.println("======================================");

		assertThat(unexpectedFailCount.get()).as("예상치 못한 예외가 발생하면 안 된다.").isZero();
		assertThat(successCount.get()).as("오직 하나의 예약만 성공해야 한다.").isEqualTo(1);
		assertThat(expectedFailCount.get()).as("나머지 요청은 예약 충돌로 종료되어야 한다.")
			.isEqualTo(threadCount - 1);
		assertThat(reservationCount).as("DB에도 오직 하나의 예약만 기록되어야 한다.").isEqualTo(1);
	}

	@Test
	@DisplayName("서로 다른 숙소는 같은 날짜여도 동시 예약이 모두 성공해야 한다")
	void differentAccommodations_bothSucceed() throws InterruptedException {
		// given
		Member host2 = memberRepository.save(Member.builder().email("host2@test.com").nickname("Host2").build());
		Accommodation accommodation2 = accommodationRepository.save(Accommodation.builder()
			.name("Test Accommodation 2")
			.basePrice(200000L)
			.address(Address.builder().country("KR").build())
			.occupancyPolicy(OccupancyPolicy.builder().maxOccupancy(2).build())
			.member(host2)
			.checkInTime(LocalTime.of(15, 0))
			.checkOutTime(LocalTime.of(11, 0))
			.timeZoneId(TIME_ZONE_ID)
			.status(AccommodationStatus.PUBLISHED)
			.build());
		seedInventory(accommodation2);

		ExecutorService executorService = Executors.newFixedThreadPool(2);
		CountDownLatch readyLatch = new CountDownLatch(2);
		CountDownLatch startLatch = new CountDownLatch(1);
		CountDownLatch doneLatch = new CountDownLatch(2);

		AtomicInteger successCount = new AtomicInteger(0);
		AtomicInteger unexpectedFailCount = new AtomicInteger(0);

		LocalDate checkInDate = WINDOW_START.plusDays(30);
		LocalDate checkOutDate = checkInDate.plusDays(2);

		Member guestA = guests.get(0);
		Member guestB = guests.get(1);

		// when - 같은 날짜, 다른 숙소
		executorService.submit(() -> {
			try {
				readyLatch.countDown();
				startLatch.await();
				createPendingReservation(checkoutService,
					new ReservationCreateCommand(accommodation.getId(), checkInDate, checkOutDate, 2),
					guestA.getId(),
					"different accommodation A");
				successCount.incrementAndGet();
			} catch (Exception e) {
				unexpectedFailCount.incrementAndGet();
				System.err.println("숙소1 실패: " + e.getClass().getSimpleName());
			} finally {
				doneLatch.countDown();
			}
		});

		executorService.submit(() -> {
			try {
				readyLatch.countDown();
				startLatch.await();
				createPendingReservation(checkoutService,
					new ReservationCreateCommand(accommodation2.getId(), checkInDate, checkOutDate, 2),
					guestB.getId(),
					"different accommodation B");
				successCount.incrementAndGet();
			} catch (Exception e) {
				unexpectedFailCount.incrementAndGet();
				System.err.println("숙소2 실패: " + e.getClass().getSimpleName());
			} finally {
				doneLatch.countDown();
			}
		});

		readyLatch.await();
		startLatch.countDown();
		doneLatch.await();
		executorService.shutdown();

		// then
		long reservationCount = reservationRepository.count();

		System.out.println("======================================");
		System.out.println("서로 다른 숙소 동시 예약 테스트");
		System.out.println("예약 성공: " + successCount.get());
		System.out.println("예상치 못한 실패: " + unexpectedFailCount.get());
		System.out.println("DB 예약 수: " + reservationCount);
		System.out.println("======================================");

		assertThat(unexpectedFailCount.get()).as("예상치 못한 예외가 발생하면 안 된다.").isZero();
		assertThat(successCount.get()).as("서로 다른 숙소이므로 둘 다 성공해야 한다.").isEqualTo(2);
		assertThat(reservationCount).as("DB에 2건의 예약이 있어야 한다.").isEqualTo(2);
	}

	@Test
	@DisplayName("날짜가 겹치는 두 예약을 동시에 진행할 때 데드락이 발생하지 않아야 한다")
	void deadlockAvoidanceTest() throws InterruptedException {
		// given
		ExecutorService executorService = Executors.newFixedThreadPool(2);
		CountDownLatch readyLatch = new CountDownLatch(2);
		CountDownLatch startLatch = new CountDownLatch(1);
		CountDownLatch doneLatch = new CountDownLatch(2);

		AtomicInteger successCount = new AtomicInteger(0);
		AtomicInteger failCount = new AtomicInteger(0);
		AtomicInteger unexpectedFailCount = new AtomicInteger(0);

		LocalDate baseDate = WINDOW_START.plusDays(30);
		ReservationCreateCommand requestA = new ReservationCreateCommand(
			accommodation.getId(),
			baseDate.plusDays(1),
			baseDate.plusDays(3),
			2);

		ReservationCreateCommand requestB = new ReservationCreateCommand(
			accommodation.getId(),
			baseDate,
			baseDate.plusDays(2),
			2);

		Member guestA = guests.get(0);
		Member guestB = guests.get(1);

		// when
		executorService.submit(() -> {
			try {
				readyLatch.countDown();
				startLatch.await();
				createPendingReservation(checkoutService,
					requestA, guestA.getId(), "overlap request A");
				successCount.incrementAndGet();
			} catch (CoreException e) {
				if (isExpectedContention(e)) {
					failCount.incrementAndGet();
				} else {
					unexpectedFailCount.incrementAndGet();
					System.err.println("Unexpected for User A: " + e.getErrorType());
				}
			} catch (Exception e) {
				unexpectedFailCount.incrementAndGet();
				System.err.println("Unexpected for User A: " + e.getClass().getSimpleName());
			} finally {
				doneLatch.countDown();
			}
		});

		executorService.submit(() -> {
			try {
				readyLatch.countDown();
				startLatch.await();
				createPendingReservation(checkoutService,
					requestB, guestB.getId(), "overlap request B");
				successCount.incrementAndGet();
			} catch (CoreException e) {
				if (isExpectedContention(e)) {
					failCount.incrementAndGet();
				} else {
					unexpectedFailCount.incrementAndGet();
					System.err.println("Unexpected for User B: " + e.getErrorType());
				}
			} catch (Exception e) {
				unexpectedFailCount.incrementAndGet();
				System.err.println("Unexpected for User B: " + e.getClass().getSimpleName());
			} finally {
				doneLatch.countDown();
			}
		});

		readyLatch.await();
		startLatch.countDown();
		doneLatch.await();
		executorService.shutdown();

		// then
		long reservationCount = reservationRepository.count();

		System.out.println("======================================");
		System.out.println("데드락 테스트 결과");
		System.out.println("총 시도: 2");
		System.out.println("예약 성공: " + successCount.get());
		System.out.println("예약 실패: " + failCount.get());
		System.out.println("예상치 못한 실패: " + unexpectedFailCount.get());
		System.out.println("DB 예약 수: " + reservationCount);
		System.out.println("======================================");

		assertThat(unexpectedFailCount.get()).as("예상치 못한 예외가 발생하면 안 된다.").isZero();
		assertThat(successCount.get()).as("두 예약 중 하나는 성공해야 한다.").isEqualTo(1);
		assertThat(failCount.get()).as("두 예약 중 하나는 실패해야 한다.").isEqualTo(1);
		assertThat(reservationCount).as("DB에는 최종적으로 하나의 예약만 있어야 한다.").isEqualTo(1);
	}

	private void seedInventory(Accommodation target) {
		inventoryManager.seed(
			target.getId(), BOOKING_WINDOW.startInclusive(), BOOKING_WINDOW.endExclusive());
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class FixedClockConfiguration {
		@Bean
		@Primary
		Clock reservationConcurrencyClock() {
			return Clock.fixed(NOW, ZoneOffset.UTC);
		}
	}

	// 날짜 충돌(R002)과 재고 잠금 경합(R025)은 동시 예약에서 기대한 실패
	private static boolean isExpectedContention(CoreException exception) {
		return exception.getErrorType() == ErrorType.RESERVATION_CONFLICT
			|| exception.getErrorType() == ErrorType.RESERVATION_INVENTORY_BUSY;
	}
}
