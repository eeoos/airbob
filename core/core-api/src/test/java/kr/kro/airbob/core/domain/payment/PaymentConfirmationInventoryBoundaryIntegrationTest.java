package kr.kro.airbob.core.domain.payment;

import static kr.kro.airbob.core.domain.reservation.ReservationCheckoutTestDriver.createPendingReservation;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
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
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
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
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import kr.kro.airbob.core.api.controller.v1.payment.request.PaymentRequest;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponse;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponse.Accepted;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.OccupancyPolicy;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.accommodation.repository.OccupancyPolicyRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.domain.payment.repository.PaymentOperationRepository;
import kr.kro.airbob.core.domain.reservation.Reservation;
import kr.kro.airbob.core.domain.reservation.ReservationCheckoutService;
import kr.kro.airbob.core.domain.reservation.ReservationCreateCommand;
import kr.kro.airbob.core.domain.reservation.ReservationInventoryBusyException;
import kr.kro.airbob.core.domain.reservation.ReservationInventoryInvariantViolationException;
import kr.kro.airbob.core.domain.reservation.ReservationStatus;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindow;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import kr.kro.airbob.core.domain.reservation.repository.ReservationHistoryRepository;
import kr.kro.airbob.core.domain.reservation.repository.ReservationRepository;
import kr.kro.airbob.core.domain.search.repository.AccommodationSearchRepository;
import kr.kro.airbob.core.support.messaging.outbox.infrastructure.jpa.OutboxMessageRepository;

@Testcontainers
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@Import(PaymentConfirmationInventoryBoundaryIntegrationTest.BoundaryClockConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("결제 승인 재고 경계 동시성")
class PaymentConfirmationInventoryBoundaryIntegrationTest {

	private static final String TIME_ZONE_ID = "UTC";
	private static final Instant CONFIRMATION_ACCEPTED_AT = Instant.parse("2026-08-17T00:00:00Z");
	private static final Instant RESERVATION_EXPIRES_AT = CONFIRMATION_ACCEPTED_AT.plusSeconds(60);
	private static final Instant NEW_RESERVATION_REQUESTED_AT = RESERVATION_EXPIRES_AT.plusSeconds(60);
	private static final LocalDate STAY_START = LocalDate.of(2026, 8, 27);
	private static final LocalDate STAY_END = STAY_START.plusDays(2);
	private static final long PAYMENT_AMOUNT = 200_000L;
	private static final UUID PAYMENT_ATTEMPT_ID = UUID.fromString("b72b0711-c957-44ee-a9ee-19aa2c6d93a5");
	private static final long BLOCK_ASSERTION_MILLIS = 500L;

	@Container
	private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.11")
		.withDatabaseName("airbobdb_payment_confirmation_inventory_boundary")
		.withCommand("--log-bin-trust-function-creators=1");

	@Container
	private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.2-alpine"))
		.withExposedPorts(6379)
		.waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1));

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
	private PlatformTransactionManager transactionManager;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private PaymentOperationCommandService commandService;
	@Autowired
	private ReservationCheckoutService reservationTransactionService;
	@Autowired
	private PaymentOperationRepository paymentOperationRepository;
	@Autowired
	private ReservationRepository reservationRepository;
	@Autowired
	private ReservationHistoryRepository historyRepository;
	@Autowired
	private AccommodationRepository accommodationRepository;
	@Autowired
	private OccupancyPolicyRepository occupancyPolicyRepository;
	@Autowired
	private MemberRepository memberRepository;
	@Autowired
	private OutboxMessageRepository outboxRepository;

	@MockitoBean
	private ElasticsearchClient elasticsearchClient;
	@MockitoBean
	private ElasticsearchOperations elasticsearchOperations;
	@MockitoBean
	private AccommodationSearchRepository accommodationSearchRepository;
	@MockitoBean
	private io.awspring.cloud.s3.S3Template s3Template;
	@MockitoBean
	private BookingWindowProvider bookingWindowProvider;

	private TransactionTemplate transactionTemplate;
	private ExecutorService executor;
	private Accommodation accommodation;
	private Member confirmingGuest;
	private Member competingGuest;
	private Reservation pendingReservation;

	@BeforeEach
	void setUp() {
		transactionTemplate = new TransactionTemplate(transactionManager);
		executor = Executors.newFixedThreadPool(2);
		clock.set(CONFIRMATION_ACCEPTED_AT);
		given(bookingWindowProvider.currentFor(TIME_ZONE_ID, NEW_RESERVATION_REQUESTED_AT))
			.willReturn(BookingWindow.startingOn(STAY_START.minusDays(1)));

		clearRows();
		createFixture();
	}

	@AfterEach
	void tearDown() throws InterruptedException {
		executor.shutdownNow();
		executor.awaitTermination(10, TimeUnit.SECONDS);
		clearRows();
	}

	@Test
	@DisplayName("만료 HOLD를 신규 예약이 먼저 인수하면 대기하던 결제 승인은 소유권 검증으로 롤백된다")
	void createCommitsFirst_confirmationRollsBack() throws Exception {
		CountDownLatch createPrepared = new CountDownLatch(1);
		CountDownLatch allowCreateCommit = new CountDownLatch(1);
		clock.set(NEW_RESERVATION_REQUESTED_AT);

		Future<?> create = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
			createCompetingReservation();
			createPrepared.countDown();
			awaitRelease(allowCreateCommit);
		}));
		awaitPrepared(createPrepared, create);

		clock.set(CONFIRMATION_ACCEPTED_AT);
		Future<Accepted> confirmation = executor.submit(() -> transactionTemplate
			.execute(status -> PaymentOperationResponse.Accepted.from(commandService.requestConfirmation(
				confirmationRequest().toConfirmation(), confirmingGuest.getId()))));

		try {
			assertBlocked(confirmation);
		} finally {
			allowCreateCommit.countDown();
		}

		create.get(10, TimeUnit.SECONDS);
		assertFutureFailedWith(
			confirmation, ReservationInventoryInvariantViolationException.class);
		assertThat(reservationRepository.findByReservationUid(pendingReservation.getReservationUid())
			.orElseThrow().getStatus()).isEqualTo(ReservationStatus.PAYMENT_PENDING);
		assertThat(reservationRepository.count()).isEqualTo(2);
		assertThat(paymentOperationRepository.count()).isZero();
	}

	@Test
	@DisplayName("결제 승인이 inventory를 잡고 있으면 신규 예약은 NOWAIT busy로 빠르게 롤백된다")
	void confirmationCommitsFirst_createRollsBack() throws Exception {
		CountDownLatch confirmationPrepared = new CountDownLatch(1);
		CountDownLatch allowConfirmationCommit = new CountDownLatch(1);
		clock.set(CONFIRMATION_ACCEPTED_AT);

		Future<Accepted> confirmation = executor.submit(() -> transactionTemplate.execute(status -> {
			Accepted accepted = PaymentOperationResponse.Accepted.from(commandService.requestConfirmation(
				confirmationRequest().toConfirmation(), confirmingGuest.getId()));
			confirmationPrepared.countDown();
			awaitRelease(allowConfirmationCommit);
			return accepted;
		}));
		awaitPrepared(confirmationPrepared, confirmation);

		clock.set(NEW_RESERVATION_REQUESTED_AT);
		Future<?> create = executor.submit(this::createCompetingReservation);

		assertFutureFailedWith(create, ReservationInventoryBusyException.class);
		allowConfirmationCommit.countDown();

		confirmation.get(10, TimeUnit.SECONDS);
		assertThat(reservationRepository.findByReservationUid(pendingReservation.getReservationUid())
			.orElseThrow().getStatus()).isEqualTo(ReservationStatus.PAYMENT_PROCESSING);
		assertThat(reservationRepository.count()).isOne();
		assertThat(paymentOperationRepository.count()).isOne();
	}

	@Test
	@DisplayName("결제 승인은 커밋할 때까지 해당 날짜 inventory 행 잠금을 보유한다")
	void confirmationHoldsInventoryDayRowsUntilCommit() throws Exception {
		CountDownLatch confirmationPrepared = new CountDownLatch(1);
		CountDownLatch allowConfirmationCommit = new CountDownLatch(1);

		Future<Accepted> confirmation = executor.submit(() -> transactionTemplate.execute(status -> {
			Accepted accepted = PaymentOperationResponse.Accepted.from(commandService.requestConfirmation(
				confirmationRequest().toConfirmation(), confirmingGuest.getId()));
			confirmationPrepared.countDown();
			awaitRelease(allowConfirmationCommit);
			return accepted;
		}));
		awaitPrepared(confirmationPrepared, confirmation);

		Future<?> inventoryLockProbe = executor
			.submit(() -> transactionTemplate.executeWithoutResult(status -> jdbc.queryForList("""
				SELECT stay_date
				FROM accommodation_inventory_day
				WHERE accommodation_id = ?
				  AND stay_date >= ?
				  AND stay_date < ?
				ORDER BY stay_date
				FOR UPDATE
				""", LocalDate.class, accommodation.getId(), STAY_START, STAY_END)));

		try {
			assertBlocked(inventoryLockProbe);
		} finally {
			allowConfirmationCommit.countDown();
		}

		confirmation.get(10, TimeUnit.SECONDS);
		inventoryLockProbe.get(10, TimeUnit.SECONDS);
	}

	private void createFixture() {
		Member host = memberRepository.save(
			Member.builder().email("boundary-host@test.com").nickname("boundary-host").build());
		confirmingGuest = memberRepository.save(
			Member.builder().email("boundary-confirm@test.com").nickname("boundary-confirm").build());
		competingGuest = memberRepository.save(
			Member.builder().email("boundary-create@test.com").nickname("boundary-create").build());

		accommodation = accommodationRepository.save(Accommodation.builder()
			.name("Boundary accommodation")
			.basePrice(100_000L)
			.currency("KRW")
			.occupancyPolicy(OccupancyPolicy.builder().maxOccupancy(4).build())
			.member(host)
			.checkInTime(LocalTime.of(15, 0))
			.checkOutTime(LocalTime.of(11, 0))
			.timeZoneId(TIME_ZONE_ID)
			.status(AccommodationStatus.PUBLISHED)
			.build());

		pendingReservation = reservationRepository.saveAndFlush(Reservation.builder()
			.reservationUid(UUID.randomUUID())
			.reservationCode("BOUNDARY1")
			.accommodation(accommodation)
			.guest(confirmingGuest)
			.checkInDate(STAY_START)
			.checkOutDate(STAY_END)
			.checkInAt(STAY_START.atTime(15, 0).toInstant(ZoneOffset.UTC))
			.checkOutAt(STAY_END.atTime(11, 0).toInstant(ZoneOffset.UTC))
			.timeZoneId(TIME_ZONE_ID)
			.guestCount(2)
			.totalPrice(PAYMENT_AMOUNT)
			.discountAmount(0L)
			.currency("KRW")
			.status(ReservationStatus.PAYMENT_PENDING)
			.expiresAt(RESERVATION_EXPIRES_AT)
			.paymentAttemptRequired(true)
			.paymentAttemptUid(PAYMENT_ATTEMPT_ID)
			.paymentAttemptStartedAt(CONFIRMATION_ACCEPTED_AT.minusSeconds(30))
			.build());

		jdbc.batchUpdate("""
			INSERT INTO accommodation_inventory_day (
			  accommodation_id, stay_date, state, reservation_id, hold_expires_at
			) VALUES (?, ?, 'HOLD', ?, ?)
			""", STAY_START.datesUntil(STAY_END)
			.map(stayDate -> new Object[] {
				accommodation.getId(), stayDate, pendingReservation.getId(), RESERVATION_EXPIRES_AT
			})
			.toList());
	}

	private void createCompetingReservation() {
		createPendingReservation(reservationTransactionService,
			new ReservationCreateCommand(accommodation.getId(), STAY_START, STAY_END, 2),
			competingGuest.getId(),
			"inventory boundary concurrency test");
	}

	private PaymentRequest.Confirm confirmationRequest() {
		return new PaymentRequest.Confirm(
			"boundary-payment-key",
			pendingReservation.getReservationUid().toString(),
			Math.toIntExact(PAYMENT_AMOUNT),
			PAYMENT_ATTEMPT_ID);
	}

	private void clearRows() {
		outboxRepository.deleteAllInBatch();
		paymentOperationRepository.deleteAllInBatch();
		historyRepository.deleteAllInBatch();
		jdbc.update("DELETE FROM accommodation_inventory_day");
		reservationRepository.deleteAllInBatch();
		accommodationRepository.deleteAllInBatch();
		memberRepository.deleteAllInBatch();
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

	private void assertFutureFailedWith(
		Future<?> future,
		Class<? extends Throwable> expectedCause) {
		assertThatThrownBy(() -> future.get(10, TimeUnit.SECONDS))
			.isInstanceOf(ExecutionException.class)
			.hasCauseInstanceOf(expectedCause);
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

	@TestConfiguration(proxyBeanMethods = false)
	static class BoundaryClockConfiguration {
		@Bean
		@Primary
		AdjustableClock paymentConfirmationInventoryBoundaryClock() {
			return new AdjustableClock(CONFIRMATION_ACCEPTED_AT);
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
