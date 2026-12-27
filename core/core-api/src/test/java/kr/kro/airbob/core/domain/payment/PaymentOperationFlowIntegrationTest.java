package kr.kro.airbob.core.domain.payment;

import static kr.kro.airbob.core.domain.payment.PaymentOperationStatus.APPLIED;
import static kr.kro.airbob.core.domain.payment.PaymentOperationStatus.DECLINED;
import static kr.kro.airbob.core.domain.payment.PaymentOperationStatus.EXECUTING;
import static kr.kro.airbob.core.domain.payment.PaymentOperationStatus.MANUAL_REVIEW;
import static kr.kro.airbob.core.domain.payment.PaymentOperationStatus.QUEUED;
import static kr.kro.airbob.core.domain.payment.PaymentOperationStatus.WAITING_RETRY;
import static kr.kro.airbob.core.domain.reservation.ReservationStatus.CANCELLATION_PENDING;
import static kr.kro.airbob.core.domain.reservation.ReservationStatus.CANCELLED;
import static kr.kro.airbob.core.domain.reservation.ReservationStatus.CONFIRMED;
import static kr.kro.airbob.core.domain.reservation.ReservationStatus.EXPIRED;
import static kr.kro.airbob.core.domain.reservation.ReservationStatus.PAYMENT_PENDING;
import static kr.kro.airbob.core.domain.reservation.ReservationStatus.PAYMENT_PROCESSING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.api.controller.ApiControllerAdvice;
import kr.kro.airbob.core.api.controller.v1.payment.PaymentController;
import kr.kro.airbob.core.api.controller.v1.payment.PaymentOperationController;
import kr.kro.airbob.core.api.controller.v1.payment.request.PaymentRequestDto;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponseDto;
import kr.kro.airbob.core.api.security.CurrentMemberIdArgumentResolver;
import kr.kro.airbob.core.domain.coupon.CouponTimeProvider;
import kr.kro.airbob.core.domain.coupon.CouponUsageManager;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertOutboxPublisher;
import kr.kro.airbob.core.domain.payment.config.PaymentOperationProperties;
import kr.kro.airbob.core.domain.payment.gateway.CancelledPayment;
import kr.kro.airbob.core.domain.payment.gateway.ConfirmedPayment;
import kr.kro.airbob.core.domain.payment.gateway.PaymentGatewayResult;
import kr.kro.airbob.core.domain.payment.gateway.PaymentProviderCommand;
import kr.kro.airbob.core.domain.payment.gateway.PaymentProviderGateway;
import kr.kro.airbob.core.domain.payment.infrastructure.lock.MysqlPaymentOperationExecutionFence;
import kr.kro.airbob.core.domain.payment.messaging.event.PaymentOperationExecutionRequestedV1;
import kr.kro.airbob.core.domain.payment.messaging.kafka.PaymentOperationExecutionListener;
import kr.kro.airbob.core.domain.payment.repository.PaymentOperationRepository;
import kr.kro.airbob.core.domain.payment.repository.PaymentRepository;
import kr.kro.airbob.core.domain.payment.repository.PaymentTransactionRepository;
import kr.kro.airbob.core.domain.reservation.ReservationHistoryWriter;
import kr.kro.airbob.core.domain.reservation.ReservationReader;
import kr.kro.airbob.core.domain.reservation.ReservationStatus;
import kr.kro.airbob.core.domain.reservation.inventory.AccommodationInventoryDayRepository;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.core.domain.reservation.repository.ReservationHistoryBatchWriter;
import kr.kro.airbob.core.domain.reservation.repository.ReservationHistoryRepository;
import kr.kro.airbob.core.domain.reservation.repository.ReservationRepository;
import kr.kro.airbob.core.domain.search.AccommodationSearchVersionWriter;
import kr.kro.airbob.core.domain.search.messaging.event.AccommodationSearchRefreshRequestedV1;
import kr.kro.airbob.core.domain.search.messaging.outbox.OutboxAccommodationSearchRefreshPublisher;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.messaging.event.IntegrationEventCodec;
import kr.kro.airbob.core.support.messaging.outbox.infrastructure.jpa.JpaOutboxWriter;
import kr.kro.airbob.core.support.messaging.outbox.infrastructure.jpa.OutboxMessage;
import kr.kro.airbob.core.support.messaging.outbox.infrastructure.jpa.OutboxMessageRepository;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import kr.kro.airbob.testsupport.PromotionFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

@ContainerDataJpaTest
@ActiveProfiles("test")
@Import({
	JpaAuditingConfiguration.class,
	QueryDslConfiguration.class,
	CouponTimeProvider.class,
	CouponUsageManager.class,
	AccommodationInventoryDayRepository.class,
	ReservationInventoryManager.class,
	IntegrationEventCodec.class,
	JpaOutboxWriter.class,
	OutboxAccommodationSearchRefreshPublisher.class,
	AccommodationSearchVersionWriter.class,
	PaymentOperationCommandService.class,
	ReservationReader.class,
	ReservationHistoryWriter.class,
	ReservationHistoryBatchWriter.class,
	PaymentCancellationCommandService.class,
	PaymentReader.class,
	PaymentTransactionReader.class,
	PaymentQueryService.class,
	PaymentOperationReader.class,
	PaymentOperationWriter.class,
	PaymentOperationLeaseManager.class,
	PaymentOperationManualReviewCommandService.class,
	PaymentOperationManualReviewProcessor.class,
	PaymentOperationManualResolutionRecorder.class,
	PaymentOperationExecutionService.class,
	MysqlPaymentOperationExecutionFence.class,
	PaymentOperationFinalizer.class,
	PaymentOperationQueryService.class,
	PaymentOperationRecoveryService.class,
	PaymentOperationFlowIntegrationTest.FlowTestConfiguration.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class PaymentOperationFlowIntegrationTest {

	private static final UUID RESERVATION_UID = UUID.fromString("3aa4adf4-a748-46a8-90ec-a24c75591bcb");
	private static final UUID ACCOMMODATION_UID = UUID.fromString("79709a85-260d-44bb-9877-4c43825c30a7");
	private static final UUID PAYMENT_ATTEMPT_ID = UUID.fromString("b72b0711-c957-44ee-a9ee-19aa2c6d93a5");
	private static final String PAYMENT_KEY = "task-ten-provider-payment-key";
	private static final long AMOUNT = 90_000L;
	private static final Instant NOW = Instant.parse("2026-08-14T00:00:00Z");
	private static final Duration RETRY_DELAY = Duration.ofSeconds(10);
	private static final Duration RETRY_MAX_DELAY = Duration.ofMinutes(5);
	private static final int MAX_ATTEMPTS = 5;
	private static final List<Duration> UNKNOWN_RETRY_DELAYS = List.of(
		Duration.ofSeconds(10),
		Duration.ofSeconds(20),
		Duration.ofSeconds(40),
		Duration.ofSeconds(80));

	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private JsonMapper objectMapper;
	@Autowired
	private AdjustableClock clock;
	@Autowired
	private ScriptedPaymentGateway gateway;
	@Autowired
	private PaymentOperationCommandService commandService;
	@Autowired
	private PaymentCancellationCommandService cancellationCommandService;
	@Autowired
	private PaymentOperationExecutionService executor;
	@Autowired
	private PaymentOperationLeaseManager leaseManager;
	@Autowired
	private PaymentOperationQueryService queryService;
	@Autowired
	private PaymentQueryService paymentQueryService;
	@Autowired
	private PaymentOperationManualReviewCommandService manualReviewCommandService;
	@Autowired
	private PaymentOperationRecoveryService recoveryService;
	@Autowired
	private PaymentOperationRepository operationRepository;
	@Autowired
	private ReservationRepository reservationRepository;
	@Autowired
	private ReservationHistoryRepository historyRepository;
	@Autowired
	private PaymentRepository paymentRepository;
	@Autowired
	private PaymentTransactionRepository transactionRepository;
	@Autowired
	private OutboxMessageRepository outboxRepository;
	@Autowired
	private IntegrationEventCodec eventCodec;

	private MockMvc mockMvc;
	private PaymentOperationExecutionListener listener;
	private long ownerId;
	private long nonOwnerId;
	private long hostId;
	private long reservationId;
	private long memberCouponId;
	private final Map<UUID, String> acceptedStatusUrls = new HashMap<>();

	@BeforeEach
	void setUp() {
		dropFailureTriggers();
		clearFixtureRows();
		clock.set(NOW);
		gateway.reset();
		acceptedStatusUrls.clear();
		insertPendingReservationFixture();

		PaymentController paymentController = new PaymentController(commandService, null);
		PaymentOperationController operationController = new PaymentOperationController(queryService);
		mockMvc = MockMvcBuilders.standaloneSetup(paymentController, operationController)
			.setControllerAdvice(new ApiControllerAdvice())
			.setCustomArgumentResolvers(new CurrentMemberIdArgumentResolver())
			.setMessageConverters(new JacksonJsonHttpMessageConverter(objectMapper))
			.build();
		listener = new PaymentOperationExecutionListener(eventCodec, executor, null, null);
	}

	@AfterEach
	void tearDown() {
		UserContext.clear();
		dropFailureTriggers();
	}

	@Test
	void ownerRequest_thenApproved() throws Exception {
		MvcResult accepted = accept(ownerId, status().isAccepted());
		UUID operationUid = acceptedOperationUid(accepted);
		assertThat(responseData(accepted).path("status").asString()).isEqualTo("PENDING");
		assertNoSecret(accepted.getResponse().getContentAsString());
		assertDurableState(operationUid, QUEUED, PAYMENT_PROCESSING, 0, 0, List.of());

		gateway.enqueueConfirm(approved());
		deliverLatestExecutionEvent();

		assertDurableState(operationUid, APPLIED, CONFIRMED, 1, 1,
			List.of(AccommodationSearchRefreshRequestedV1.DESCRIPTOR.eventType()));
		assertLedgerType(operationUid, PaymentTransactionType.CONFIRM);
		assertOperationPrivacy(operationUid, "SUCCEEDED");
	}

	@Test
	void outboxFailureDuringAcceptance() throws Exception {
		createOutboxFailureTrigger();

		MvcResult failed = accept(ownerId, status().is5xxServerError());

		assertThat(operationRepository.count()).isZero();
		assertThat(reservationRepository.findById(reservationId).orElseThrow().getStatus())
			.isEqualTo(PAYMENT_PENDING);
		assertThat(paymentRepository.count()).isZero();
		assertThat(transactionRepository.count()).isZero();
		assertTerminalOutboxTypes(List.of());
		assertThat(outboxRepository.count()).isZero();
		assertThat(historyRepository.count()).isZero();
		assertNoSecret(failed.getResponse().getContentAsString());
	}

	@Test
	void paymentAttemptConsumptionRollsBackWithOutboxAndSameTokenCanRetry() throws Exception {
		createOutboxFailureTrigger();

		MvcResult failed = accept(ownerId, PAYMENT_ATTEMPT_ID, status().is5xxServerError());

		assertThat(operationRepository.count()).isZero();
		assertThat(reservationRepository.findById(reservationId).orElseThrow().getStatus())
			.isEqualTo(PAYMENT_PENDING);
		assertThat(paymentAttemptConsumedAt()).isNull();
		assertThat(outboxRepository.count()).isZero();
		assertThat(historyRepository.count()).isZero();

		dropFailureTriggers();

		MvcResult accepted = accept(ownerId, PAYMENT_ATTEMPT_ID, status().isAccepted());

		assertThat(acceptedOperationUid(accepted)).isNotNull();
		assertThat(operationRepository.count()).isOne();
		assertThat(reservationRepository.findById(reservationId).orElseThrow().getStatus())
			.isEqualTo(PAYMENT_PROCESSING);
		assertThat(paymentAttemptConsumedAt()).isEqualTo(NOW);
		assertNoSecret(failed.getResponse().getContentAsString());
	}

	@Test
	void missingPaymentAttemptIsRejectedBeforeAnyStateChange() throws Exception {
		MvcResult rejected = accept(ownerId, null, status().isBadRequest());

		assertThat(operationRepository.count()).isZero();
		assertThat(reservationRepository.findById(reservationId).orElseThrow().getStatus())
			.isEqualTo(PAYMENT_PENDING);
		assertThat(paymentAttemptConsumedAt()).isNull();
		assertThat(historyRepository.count()).isZero();
		assertThat(outboxRepository.count()).isZero();
		assertNoSecret(rejected.getResponse().getContentAsString());
	}

	@Test
	void duplicateHttpAndKafkaDelivery() throws Exception {
		MvcResult first = accept(ownerId, status().isAccepted());
		MvcResult duplicate = accept(ownerId, status().isAccepted());
		UUID operationUid = acceptedOperationUid(first);
		assertThat(acceptedOperationUid(duplicate)).isEqualTo(operationUid);
		assertThat(operationRepository.count()).isOne();
		assertThat(executionOutboxes()).hasSize(1);

		gateway.enqueueConfirm(approved());
		String message = latestExecutionPayload();
		deliver(message);
		deliver(message);

		assertThat(gateway.calls()).containsExactly("confirm");
		assertDurableState(operationUid, APPLIED, CONFIRMED, 1, 1,
			List.of(AccommodationSearchRefreshRequestedV1.DESCRIPTOR.eventType()));
		assertLedgerType(operationUid, PaymentTransactionType.CONFIRM);
		assertOperationPrivacy(operationUid, "SUCCEEDED");
	}

	@Test
	@DisplayName("대문자로 쓴 주문 ID의 재요청도 같은 예약 UID로 읽어 기존 작업을 응답한다")
	void uppercaseOrderIdReplaysTheExistingOperation() throws Exception {
		MvcResult first = accept(ownerId, status().isAccepted());

		MvcResult uppercase = acceptWithOrderId(ownerId, RESERVATION_UID.toString().toUpperCase(Locale.ROOT),
			status().isAccepted());

		assertThat(acceptedOperationUid(uppercase)).isEqualTo(acceptedOperationUid(first));
		assertThat(operationRepository.count()).isOne();
		assertThat(executionOutboxes()).hasSize(1);
	}

	@Test
	void connectFailure_thenRetry_thenApproved() throws Exception {
		UUID operationUid = acceptedOperationUid(accept(ownerId, status().isAccepted()));
		gateway.enqueueConfirm(new PaymentGatewayResult.RetryableFailure(
			"CONNECTION_FAILED", "provider connection failed"));
		deliverLatestExecutionEvent();

		assertDurableState(operationUid, WAITING_RETRY, PAYMENT_PROCESSING, 0, 0, List.of());
		assertOperationPrivacy(operationUid, "PENDING");

		clock.advance(RETRY_DELAY.plusSeconds(1));
		assertThat(recoveryService.recoverDue().enqueued()).isOne();
		gateway.enqueueConfirm(approved());
		deliverLatestExecutionEvent();

		assertThat(gateway.calls()).containsExactly("confirm", "confirm");
		assertConfirmCommands(operationUid, 2);
		assertDurableState(operationUid, APPLIED, CONFIRMED, 1, 1,
			List.of(AccommodationSearchRefreshRequestedV1.DESCRIPTOR.eventType()));
		assertOperationPrivacy(operationUid, "SUCCEEDED");
	}

	@Test
	void readTimeout_thenInquiryApproved() throws Exception {
		UUID operationUid = acceptedOperationUid(accept(ownerId, status().isAccepted()));
		gateway.enqueueConfirm(new PaymentGatewayResult.OutcomeUnknown(
			"READ_TIMEOUT", "provider response unavailable"));
		deliverLatestExecutionEvent();

		assertDurableState(operationUid, WAITING_RETRY, PAYMENT_PROCESSING, 0, 0, List.of());
		assertOperationPrivacy(operationUid, "PENDING");

		clock.advance(RETRY_DELAY.plusSeconds(1));
		assertThat(recoveryService.recoverDue().enqueued()).isOne();
		gateway.enqueueInquiry(approved());
		deliverLatestExecutionEvent();

		assertThat(gateway.calls()).containsExactly("confirm", "inquire");
		assertDurableState(operationUid, APPLIED, CONFIRMED, 1, 1,
			List.of(AccommodationSearchRefreshRequestedV1.DESCRIPTOR.eventType()));
		assertOperationPrivacy(operationUid, "SUCCEEDED");
	}

	@Test
	void successResponse_thenDbRollback_thenInquiry() throws Exception {
		UUID operationUid = acceptedOperationUid(accept(ownerId, status().isAccepted()));
		gateway.enqueueConfirm(approved());
		createLedgerFailureTrigger();

		assertThatThrownBy(this::deliverLatestExecutionEvent)
			.isInstanceOf(RuntimeException.class);
		dropLedgerFailureTrigger();

		assertThat(gateway.calls()).containsExactly("confirm");
		assertDurableState(operationUid, EXECUTING, PAYMENT_PROCESSING, 0, 0, List.of());
		assertOperationPrivacy(operationUid, "PROCESSING");

		clock.advance(Duration.ofSeconds(31));
		assertThat(recoveryService.recoverDue().enqueued()).isOne();
		assertDurableState(operationUid, QUEUED, PAYMENT_PROCESSING, 0, 0, List.of());
		gateway.enqueueInquiry(approved());
		deliverLatestExecutionEvent();

		assertThat(gateway.calls()).containsExactly("confirm", "inquire");
		assertDurableState(operationUid, APPLIED, CONFIRMED, 1, 1,
			List.of(AccommodationSearchRefreshRequestedV1.DESCRIPTOR.eventType()));
		assertLedgerType(operationUid, PaymentTransactionType.CONFIRM);
		assertOperationPrivacy(operationUid, "SUCCEEDED");
	}

	@Test
	void cancellationCommandThroughOutboxAppliesFullProviderCancellation() throws Exception {
		preparePaidConfirmedReservation();

		var accepted = PaymentOperationResponseDto.Cancellation.from(cancellationCommandService.requestCancellation(
			RESERVATION_UID,
			new PaymentCancellation("사용자 요청", AMOUNT),
			ownerId));
		UUID operationUid = accepted.operationId();
		acceptedStatusUrls.put(operationUid, accepted.statusUrl());
		assertDurableState(operationUid, QUEUED, CANCELLATION_PENDING, 1, 0, List.of());

		gateway.enqueueCancel(cancelled());
		deliverLatestExecutionEvent();

		assertThat(gateway.calls()).containsExactly("cancel");
		assertDurableState(operationUid, APPLIED, CANCELLED, 1, 1,
			List.of(AccommodationSearchRefreshRequestedV1.DESCRIPTOR.eventType()));
		assertThat(paymentRepository.findByReservationId(reservationId).orElseThrow())
			.extracting(payment -> payment.getStatus(), payment -> payment.getBalanceAmount())
			.containsExactly(PaymentStatus.CANCELED, 0L);
		assertThat(transactionRepository.findAll()).singleElement().satisfies(ledger -> {
			assertThat(ledger.getTransactionType()).isEqualTo(PaymentTransactionType.CANCEL);
			assertThat(ledger.getCancelAmount()).isEqualTo(AMOUNT);
			assertThat(ledger.getCancelReason()).isEqualTo("사용자 요청");
			assertThat(ledger.getTransactionKey()).isEqualTo("cancel-transaction-key");
			assertThat(ledger.getCanceledAt()).isEqualTo(NOW.plusSeconds(1));
		});
		assertThat(isCouponUsed()).isFalse();
		assertOperationPrivacy(operationUid, "SUCCEEDED");
	}

	@Test
	void cancellationProviderSuccessThenDbRollbackRecoversByCancellationInquiry() throws Exception {
		preparePaidConfirmedReservation();
		var accepted = PaymentOperationResponseDto.Cancellation.from(cancellationCommandService.requestCancellation(
			RESERVATION_UID,
			new PaymentCancellation("사용자 요청", null),
			ownerId));
		UUID operationUid = accepted.operationId();
		acceptedStatusUrls.put(operationUid, accepted.statusUrl());
		gateway.enqueueCancel(cancelled());
		createLedgerFailureTrigger();

		assertThatThrownBy(this::deliverLatestExecutionEvent)
			.isInstanceOf(RuntimeException.class);
		dropLedgerFailureTrigger();

		assertThat(gateway.calls()).containsExactly("cancel");
		assertDurableState(operationUid, EXECUTING, CANCELLATION_PENDING, 1, 0, List.of());
		assertThat(paymentRepository.findByReservationId(reservationId).orElseThrow().getStatus())
			.isEqualTo(PaymentStatus.DONE);
		assertThat(isCouponUsed()).isTrue();

		clock.advance(Duration.ofSeconds(31));
		assertThat(recoveryService.recoverDue().enqueued()).isOne();
		PaymentOperation recovered = operationRepository.findByOperationUid(operationUid).orElseThrow();
		assertThat(recovered.getStatus()).isEqualTo(QUEUED);
		assertThat(recovered.getNextAction())
			.isEqualTo(kr.kro.airbob.core.domain.payment.PaymentOperationNextAction.INQUIRE_CANCEL);
		gateway.enqueueCancellationInquiry(cancelled());
		deliverLatestExecutionEvent();

		assertThat(gateway.calls()).containsExactly("cancel", "inquireCancel");
		assertDurableState(operationUid, APPLIED, CANCELLED, 1, 1,
			List.of(AccommodationSearchRefreshRequestedV1.DESCRIPTOR.eventType()));
		assertThat(paymentRepository.findByReservationId(reservationId).orElseThrow().getBalanceAmount())
			.isZero();
		assertLedgerType(operationUid, PaymentTransactionType.CANCEL);
		assertThat(isCouponUsed()).isFalse();
	}

	@Test
	void delayedApprovalAfterAcceptedDeadline() throws Exception {
		UUID operationUid = acceptedOperationUid(accept(ownerId, status().isAccepted()));
		clock.advance(Duration.ofMinutes(2));
		gateway.enqueueConfirm(approved());

		deliverLatestExecutionEvent();

		assertThat(gateway.calls()).containsExactly("confirm");
		assertDurableState(operationUid, APPLIED, CONFIRMED, 1, 1,
			List.of(AccommodationSearchRefreshRequestedV1.DESCRIPTOR.eventType()));
		assertThat(outboxEventTypes()).doesNotContain(
			"PAYMENT_CANCELLATION_REQUESTED");
		assertThat(isCouponUsed()).isTrue();
		assertOperationPrivacy(operationUid, "SUCCEEDED");
	}

	@Test
	void finalDeclineWithCoupon() throws Exception {
		UUID operationUid = acceptedOperationUid(accept(ownerId, status().isAccepted()));
		gateway.enqueueConfirm(new PaymentGatewayResult.Declined(
			"REJECT_CARD_PAYMENT", "issuer declined"));

		deliverLatestExecutionEvent();

		assertDurableState(operationUid, DECLINED, EXPIRED, 0, 1,
			List.of(AccommodationSearchRefreshRequestedV1.DESCRIPTOR.eventType()));
		assertLedgerType(operationUid, PaymentTransactionType.FAIL);
		assertThat(isCouponUsed()).isFalse();
		assertThat(jdbc.queryForObject(
			"SELECT reservation_id FROM member_coupon WHERE id = ?",
			Long.class,
			memberCouponId)).isEqualTo(reservationId);
		assertThat(jdbc.queryForObject(
			"SELECT used_at FROM member_coupon WHERE id = ?",
			java.time.LocalDateTime.class,
			memberCouponId)).isNull();
		assertOperationPrivacy(operationUid, "FAILED");
	}

	@Test
	void exhaustedUnknown() throws Exception {
		UUID operationUid = acceptedOperationUid(accept(ownerId, status().isAccepted()));
		gateway.enqueueConfirm(new PaymentGatewayResult.OutcomeUnknown(
			"READ_TIMEOUT", "provider response unavailable"));
		deliverLatestExecutionEvent();

		assertDurableState(operationUid, WAITING_RETRY, PAYMENT_PROCESSING, 0, 0, List.of());
		assertThat(operationRepository.findByOperationUid(operationUid).orElseThrow().getAttemptCount())
			.isOne();
		assertOperationPrivacy(operationUid, "PENDING");

		for (int attempt = 2; attempt <= MAX_ATTEMPTS; attempt++) {
			Duration retryDelay = UNKNOWN_RETRY_DELAYS.get(attempt - 2);
			clock.advance(retryDelay.minusSeconds(1));
			assertThat(recoveryService.recoverDue().enqueued()).isZero();
			clock.advance(Duration.ofSeconds(2));
			assertThat(recoveryService.recoverDue().enqueued()).isOne();

			gateway.enqueueInquiry(new PaymentGatewayResult.RetryableFailure(
				"CONNECTION_FAILED", "provider inquiry unavailable"));
			deliverLatestExecutionEvent();

			assertThat(gateway.confirmCommands()).hasSize(1);
			assertThat(gateway.inquiryCommands()).hasSize(attempt - 1);
			assertThat(gateway.calls().subList(1, gateway.calls().size())).containsOnly("inquire");
			assertThat(operationRepository.findByOperationUid(operationUid).orElseThrow().getAttemptCount())
				.isEqualTo(attempt);

			if (attempt < MAX_ATTEMPTS) {
				assertDurableState(operationUid, WAITING_RETRY, PAYMENT_PROCESSING, 0, 0, List.of());
				assertOperationPrivacy(operationUid, "PENDING");
			}
		}

		assertThat(gateway.calls()).containsExactly(
			"confirm", "inquire", "inquire", "inquire", "inquire");
		assertConfirmCommands(operationUid, 1);
		assertDurableState(operationUid, MANUAL_REVIEW, PAYMENT_PROCESSING, 0, 0, List.of());
		assertThat(operationRepository.findByOperationUid(operationUid).orElseThrow().getFailureCode())
			.isEqualTo("CONNECTION_FAILED");
		assertOperationPrivacy(operationUid, "REQUIRES_REVIEW");
	}

	@Test
	void manualReconciliationNotFoundThenExplicitMarkNotPaidNeverCallsConfirmAgain() throws Exception {
		UUID operationUid = acceptedOperationUid(accept(ownerId, status().isAccepted()));
		String originalConfirmationPayload = latestExecutionPayload();
		gateway.enqueueConfirm(new PaymentGatewayResult.ManualReviewRequired(
			"PROVIDER_RESULT_UNKNOWN", "review provider state"));
		deliver(originalConfirmationPayload);

		PaymentOperation initialReview = operationRepository.findByOperationUid(operationUid).orElseThrow();
		assertThat(initialReview.getStatus()).isEqualTo(MANUAL_REVIEW);
		manualReviewCommandService.requestReconciliation(
			operationUid, ownerId, initialReview.getVersion());
		gateway.enqueueInquiry(new PaymentGatewayResult.NotFound(
			"NOT_FOUND_PAYMENT", "not found"));
		deliverLatestExecutionEvent();

		PaymentOperation eligibleReview = operationRepository.findByOperationUid(operationUid).orElseThrow();
		assertThat(eligibleReview.getStatus()).isEqualTo(MANUAL_REVIEW);
		assertThat(eligibleReview.isNotPaidResolutionEligible()).isTrue();
		assertThat(eligibleReview.isManualReconciliationPending()).isFalse();
		manualReviewCommandService.markNotPaid(
			operationUid,
			ownerId,
			eligibleReview.getVersion(),
			PaymentOperationResolutionReason.PROVIDER_PAYMENT_NOT_FOUND,
			"provider-case/NOT-PAID-42");
		deliver(originalConfirmationPayload);

		assertThat(gateway.calls()).containsExactly("confirm", "inquire");
		assertDurableState(
			operationUid,
			DECLINED,
			EXPIRED,
			0,
			1,
			List.of(AccommodationSearchRefreshRequestedV1.DESCRIPTOR.eventType()));
		assertLedgerType(operationUid, PaymentTransactionType.FAIL);
		assertThat(isCouponUsed()).isFalse();
		assertThat(jdbc.queryForList("""
			SELECT resolution_action
			FROM payment_operation_resolution
			ORDER BY id
			""", String.class)).containsExactly(
			"RECONCILIATION_REQUESTED",
			"RECONCILIATION_RETURNED_TO_REVIEW",
			"MARKED_NOT_PAID");
	}

	@Test
	void markNotPaidWaitsForPreviouslyClaimedConfirmationToTerminate() throws Exception {
		UUID operationUid = acceptedOperationUid(accept(ownerId, status().isAccepted()));
		String staleExecutionPayload = latestExecutionPayload();
		CountDownLatch staleWorkerReachedGateway = new CountDownLatch(1);
		CountDownLatch terminateStaleWorker = new CountDownLatch(1);
		CountDownLatch markNotPaidStarted = new CountDownLatch(1);
		gateway.blockNextConfirmation(staleWorkerReachedGateway, terminateStaleWorker);
		gateway.enqueueConfirm(new PaymentGatewayResult.RetryableFailure(
			"CONNECTION_FAILED", "provider connection failed"));

		ExecutorService workers = Executors.newFixedThreadPool(2);
		Future<?> staleWorker = workers.submit(() -> deliver(staleExecutionPayload));
		Future<?> markNotPaid = null;
		try {
			assertThat(staleWorkerReachedGateway.await(5, TimeUnit.SECONDS)).isTrue();

			clock.advance(Duration.ofSeconds(31));
			assertThat(recoveryService.recoverDue().enqueued()).isOne();
			PaymentOperation recovered = operationRepository.findByOperationUid(operationUid)
				.orElseThrow();
			var automaticInquiry = leaseManager.claim(
				operationUid, recovered.getDispatchGeneration()).orElseThrow();
			leaseManager.markManualReview(
				automaticInquiry, "PROVIDER_RESULT_UNKNOWN", "review provider state");

			PaymentOperation initialReview = operationRepository.findByOperationUid(operationUid)
				.orElseThrow();
			manualReviewCommandService.requestReconciliation(
				operationUid, ownerId, initialReview.getVersion());
			PaymentOperation reconciliation = operationRepository.findByOperationUid(operationUid)
				.orElseThrow();
			var manualInquiry = leaseManager.claim(
				operationUid, reconciliation.getDispatchGeneration()).orElseThrow();
			leaseManager.returnManualReconciliationToReview(
				manualInquiry, "NOT_FOUND_PAYMENT", "not found", true);

			PaymentOperation eligibleReview = operationRepository.findByOperationUid(operationUid)
				.orElseThrow();
			assertThat(eligibleReview.isNotPaidResolutionEligible()).isTrue();
			long expectedVersion = eligibleReview.getVersion();
			markNotPaid = workers.submit(() -> {
				markNotPaidStarted.countDown();
				return manualReviewCommandService.markNotPaid(
					operationUid,
					ownerId,
					expectedVersion,
					PaymentOperationResolutionReason.PROVIDER_PAYMENT_NOT_FOUND,
					"provider-case/NOT-PAID-42");
			});
			assertThat(markNotPaidStarted.await(5, TimeUnit.SECONDS)).isTrue();

			Future<?> pendingResolution = markNotPaid;
			assertThatThrownBy(() -> pendingResolution.get(300, TimeUnit.MILLISECONDS))
				.isInstanceOf(TimeoutException.class);
			assertThat(operationRepository.findByOperationUid(operationUid).orElseThrow().getStatus())
				.isEqualTo(MANUAL_REVIEW);

			terminateStaleWorker.countDown();
			staleWorker.get(5, TimeUnit.SECONDS);
			markNotPaid.get(5, TimeUnit.SECONDS);

			assertThat(gateway.calls()).containsExactly("confirm");
			assertDurableState(
				operationUid,
				DECLINED,
				EXPIRED,
				0,
				1,
				List.of(AccommodationSearchRefreshRequestedV1.DESCRIPTOR.eventType()));
		} finally {
			terminateStaleWorker.countDown();
			workers.shutdownNow();
			assertThat(workers.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
		}
	}

	@ParameterizedTest
	@EnumSource(Outsider.class)
	@DisplayName("숙소 호스트와 다른 회원의 결제 확인·작업 조회는 없는 예약·작업과 같은 404로 거절하고 아무것도 바꾸지 않는다")
	void rejectsOutsiderConfirmationAndOperationReadLikeMissingResources(Outsider outsider) throws Exception {
		long outsiderId = outsiderId(outsider);
		PersistenceSnapshot beforeRejectedCreate = persistenceSnapshot();
		MvcResult rejectedCreate = accept(outsiderId, status().isNotFound());

		assertThat(persistenceSnapshot()).isEqualTo(beforeRejectedCreate);
		assertErrorCode(rejectedCreate, ErrorType.RESERVATION_NOT_FOUND);
		assertRejectedResponseHasNoDataOrDetails(rejectedCreate);
		assertNoSecret(rejectedCreate.getResponse().getContentAsString());

		UUID operationUid = acceptedOperationUid(accept(ownerId, status().isAccepted()));
		PersistenceSnapshot beforeRejectedRead = persistenceSnapshot();
		MvcResult rejectedRead = readOperation(operationUid, outsiderId, status().isNotFound());

		assertThat(persistenceSnapshot()).isEqualTo(beforeRejectedRead);
		assertErrorCode(rejectedRead, ErrorType.PAYMENT_OPERATION_NOT_FOUND);
		assertRejectedResponseHasNoDataOrDetails(rejectedRead);
		assertThat(rejectedRead.getResponse().getContentAsString())
			.doesNotContain(PAYMENT_KEY)
			.doesNotContain(operationUid.toString())
			.doesNotContain(RESERVATION_UID.toString());
		assertDurableState(operationUid, QUEUED, PAYMENT_PROCESSING, 0, 0, List.of());
		assertOperationPrivacy(operationUid, "PENDING");
	}

	@ParameterizedTest
	@EnumSource(Outsider.class)
	@DisplayName("숙소 호스트와 다른 회원의 결제한 예약 취소·결제 기록 조회는 없는 예약·결제와 같은 404로 거절하고 아무것도 바꾸지 않는다")
	void rejectsOutsiderCancellationAndPaymentReadLikeMissingResources(Outsider outsider) {
		long outsiderId = outsiderId(outsider);
		preparePaidConfirmedReservation();
		PersistenceSnapshot before = persistenceSnapshot();

		assertThatThrownBy(() -> cancellationCommandService.requestCancellation(
			RESERVATION_UID, new PaymentCancellation("남의 취소", AMOUNT), outsiderId))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));
		assertThatThrownBy(() -> paymentQueryService.getPaymentByOrderId(RESERVATION_UID, outsiderId))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.PAYMENT_NOT_FOUND));

		assertThat(persistenceSnapshot()).isEqualTo(before);
	}

	private long outsiderId(Outsider outsider) {
		return outsider == Outsider.HOST ? hostId : nonOwnerId;
	}

	private void assertErrorCode(MvcResult result, ErrorType expected) throws Exception {
		assertThat(objectMapper.readTree(result.getResponse().getContentAsString()).path("error").path("code")
			.asString()).isEqualTo(expected.getCode().name());
	}

	private MvcResult accept(long memberId, org.springframework.test.web.servlet.ResultMatcher expectedStatus)
		throws Exception {
		return accept(memberId, PAYMENT_ATTEMPT_ID, expectedStatus);
	}

	private MvcResult accept(
		long memberId,
		UUID paymentAttemptId,
		org.springframework.test.web.servlet.ResultMatcher expectedStatus) throws Exception {
		UserContext.set(new UserInfo(memberId));
		try {
			return mockMvc.perform(post("/api/v1/payments/confirm")
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(new PaymentRequestDto.Confirm(
					PAYMENT_KEY,
					RESERVATION_UID,
					Math.toIntExact(AMOUNT),
					paymentAttemptId))))
				.andExpect(expectedStatus)
				.andReturn();
		} finally {
			UserContext.clear();
		}
	}

	// 주문 ID 표기를 그대로 보내려고 JSON 직접 작성
	private MvcResult acceptWithOrderId(
		long memberId,
		String orderId,
		org.springframework.test.web.servlet.ResultMatcher expectedStatus) throws Exception {
		UserContext.set(new UserInfo(memberId));
		try {
			return mockMvc.perform(post("/api/v1/payments/confirm")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"payment_key\":\"" + PAYMENT_KEY + "\",\"order_id\":\"" + orderId + "\",\"amount\":"
					+ AMOUNT + ",\"payment_attempt_id\":\"" + PAYMENT_ATTEMPT_ID + "\"}"))
				.andExpect(expectedStatus)
				.andReturn();
		} finally {
			UserContext.clear();
		}
	}

	private MvcResult readOperation(
		UUID operationUid,
		long memberId,
		org.springframework.test.web.servlet.ResultMatcher expectedStatus) throws Exception {
		String statusUrl = acceptedStatusUrls.get(operationUid);
		assertThat(statusUrl)
			.as("polling must use the status_url returned by the acceptance response")
			.isNotNull();
		UserContext.set(new UserInfo(memberId));
		try {
			return mockMvc.perform(get(statusUrl))
				.andExpect(expectedStatus)
				.andReturn();
		} finally {
			UserContext.clear();
		}
	}

	private UUID acceptedOperationUid(MvcResult result) throws Exception {
		JsonNode data = responseData(result);
		UUID operationUid = UUID.fromString(data.path("operation_id").asString());
		String expectedStatusUrl = "/api/v1/payment-operations/" + operationUid;
		String returnedStatusUrl = data.path("status_url").asString();
		assertThat(returnedStatusUrl).isEqualTo(expectedStatusUrl);
		acceptedStatusUrls.put(operationUid, returnedStatusUrl);
		return operationUid;
	}

	private JsonNode responseData(MvcResult result) throws Exception {
		return objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
	}

	private void deliverLatestExecutionEvent() {
		deliver(latestExecutionPayload());
	}

	private void deliver(String message) {
		listener.handle(message, () -> {});
	}

	private String latestExecutionPayload() {
		return executionOutboxes().stream()
			.max(java.util.Comparator.comparing(OutboxMessage::getId))
			.orElseThrow()
			.getPayload();
	}

	private List<OutboxMessage> executionOutboxes() {
		return outboxRepository.findAll().stream()
			.filter(outbox -> outbox.getEventType().equals(
				PaymentOperationExecutionRequestedV1.DESCRIPTOR.eventType()))
			.toList();
	}

	private void assertDurableState(
		UUID operationUid,
		PaymentOperationStatus operationStatus,
		ReservationStatus reservationStatus,
		long paymentCount,
		long ledgerCount,
		List<String> terminalOutboxTypes) {
		PaymentOperation operation = operationRepository.findByOperationUid(operationUid).orElseThrow();
		assertThat(operationRepository.count()).isOne();
		assertThat(operation.getStatus()).isEqualTo(operationStatus);
		assertThat(reservationRepository.findById(reservationId).orElseThrow().getStatus())
			.isEqualTo(reservationStatus);
		assertThat(paymentRepository.count()).isEqualTo(paymentCount);
		assertThat(transactionRepository.countByPaymentOperationId(operation.getId()))
			.isEqualTo(ledgerCount);
		assertTerminalOutboxTypes(terminalOutboxTypes);
	}

	private void assertTerminalOutboxTypes(List<String> expected) {
		List<String> actual = outboxEventTypes().stream()
			.filter(type -> !type.equals(
				PaymentOperationExecutionRequestedV1.DESCRIPTOR.eventType()))
			.toList();
		assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
	}

	private void assertLedgerType(UUID operationUid, PaymentTransactionType expected) {
		Long operationId = operationRepository.findByOperationUid(operationUid).orElseThrow().getId();
		assertThat(transactionRepository.findAll())
			.filteredOn(transaction -> operationId.equals(transaction.getPaymentOperationId()))
			.extracting(transaction -> transaction.getTransactionType())
			.containsExactly(expected);
	}

	private void assertOperationPrivacy(UUID operationUid, String expectedStatus) throws Exception {
		MvcResult statusResponse = readOperation(operationUid, ownerId, status().isOk());
		String serializedStatus = statusResponse.getResponse().getContentAsString();
		assertThat(responseData(statusResponse).path("status").asString()).isEqualTo(expectedStatus);
		assertNoSecret(serializedStatus);

		List<OutboxMessage> executionOutboxes = executionOutboxes();
		assertThat(executionOutboxes).isNotEmpty();
		for (OutboxMessage outbox : executionOutboxes) {
			assertExecutionOutboxContract(outbox, operationUid);
			assertNoSecret(outbox.getPayload());
		}
		assertGatewayCommandsCorrelated(operationUid);
	}

	private void assertExecutionOutboxContract(OutboxMessage outbox, UUID operationUid) throws Exception {
		assertThat(outbox.getAggregateId()).isEqualTo(operationUid.toString());
		JsonNode payload = objectMapper.readTree(outbox.getPayload()).path("payload");
		assertThat(fieldNames(payload)).containsExactlyInAnyOrder(
			"operation_uid", "reservation_uid", "dispatch_generation");
		assertThat(payload.path("operation_uid").asString()).isEqualTo(operationUid.toString());
		assertThat(payload.path("reservation_uid").asString()).isEqualTo(RESERVATION_UID.toString());
		assertThat(payload.path("dispatch_generation").asLong()).isPositive();
	}

	private void assertGatewayCommandsCorrelated(UUID operationUid) {
		PaymentProviderCommand expected = expectedGatewayCommand(operationUid);
		assertThat(gateway.invocations())
			.extracting(GatewayInvocation::command)
			.allSatisfy(command -> assertThat(command).isEqualTo(expected));
	}

	private void assertConfirmCommands(UUID operationUid, int expectedCount) {
		PaymentProviderCommand expected = expectedGatewayCommand(operationUid);
		assertThat(gateway.confirmCommands())
			.hasSize(expectedCount)
			.allSatisfy(command -> assertThat(command).isEqualTo(expected));
	}

	private PaymentProviderCommand expectedGatewayCommand(UUID operationUid) {
		PaymentOperation operation = operationRepository.findByOperationUid(operationUid).orElseThrow();
		boolean cancellation = operation.isCancellation();
		return new PaymentProviderCommand(
			operationUid,
			PAYMENT_KEY,
			RESERVATION_UID.toString(),
			AMOUNT,
			(cancellation ? "airbob-cancel-" : "airbob-confirm-") + operationUid,
			cancellation ? "사용자 요청" : null);
	}

	private void assertRejectedResponseHasNoDataOrDetails(MvcResult result) throws Exception {
		JsonNode response = objectMapper.readTree(result.getResponse().getContentAsString());
		assertThat(response.path("result").asString()).isEqualTo("ERROR");
		assertThat(fieldNames(response)).containsExactlyInAnyOrder("result", "data", "error");
		assertThat(response.findValues("data")).allSatisfy(data -> assertThat(data.isNull()).isTrue());
		assertThat(response.findValues("detail")).isEmpty();
		assertThat(response.findValues("operation_id")).isEmpty();
		assertThat(response.findValues("order_id")).isEmpty();
		assertThat(response.findValues("status_url")).isEmpty();
		assertThat(response.findValues("failure_code")).isEmpty();
		assertThat(response.findValues("updated_at")).isEmpty();
	}

	private List<String> fieldNames(JsonNode node) {
		List<String> names = new ArrayList<>();
		names.addAll(node.propertyNames());
		return names;
	}

	private void assertNoSecret(String serialized) {
		assertThat(serialized)
			.doesNotContain(PAYMENT_KEY)
			.doesNotContain(PAYMENT_ATTEMPT_ID.toString())
			.doesNotContain("paymentKey")
			.doesNotContain("payment_key");
	}

	private List<String> outboxEventTypes() {
		return outboxRepository.findAll().stream().map(OutboxMessage::getEventType).toList();
	}

	private PersistenceSnapshot persistenceSnapshot() {
		List<PaymentOperation> operations = operationRepository.findAll();
		PaymentOperation operation = operations.size() == 1 ? operations.getFirst() : null;
		var reservation = reservationRepository.findById(reservationId).orElseThrow();
		return new PersistenceSnapshot(
			operations.size(),
			operation == null ? null : operation.getStatus(),
			operation == null ? null : operation.getAttemptCount(),
			operation == null ? null : operation.getVersion(),
			operation == null ? null : operation.getUpdatedAt(),
			reservationRepository.count(),
			reservation.getStatus(),
			reservation.getUpdatedAt(),
			historyRepository.count(),
			paymentRepository.count(),
			transactionRepository.count(),
			outboxRepository.count());
	}

	private PaymentGatewayResult approved() {
		ConfirmedPayment confirmed = new ConfirmedPayment(
			PAYMENT_KEY,
			RESERVATION_UID.toString(),
			AMOUNT,
			AMOUNT,
			PaymentMethod.CARD,
			PaymentStatus.DONE,
			clock.instant(),
			null);
		return new PaymentGatewayResult.Approved(confirmed);
	}

	private PaymentGatewayResult cancelled() {
		return new PaymentGatewayResult.Cancelled(new CancelledPayment(
			PAYMENT_KEY,
			RESERVATION_UID.toString(),
			AMOUNT,
			0L,
			PaymentStatus.CANCELED,
			AMOUNT,
			"사용자 요청",
			"cancel-transaction-key",
			clock.instant().plusSeconds(1)));
	}

	private void preparePaidConfirmedReservation() {
		jdbc.update("UPDATE reservation SET status = 'CONFIRMED' WHERE id = ?", reservationId);
		jdbc.update("""
			UPDATE accommodation_inventory_day
			SET state = 'OCCUPIED', hold_expires_at = NULL
			WHERE reservation_id = ?
			""", reservationId);
		jdbc.update("""
			INSERT INTO payment (
			  payment_uid, payment_key, order_id, amount, method, approved_at, created_at,
			  reservation_id, status, balance_amount, updated_at
			) VALUES (
			  UNHEX(REPLACE(?, '-', '')), ?, ?, ?, 'CARD', ?, NOW(6),
			  ?, 'DONE', ?, NOW(6)
			)
			""",
			UUID.randomUUID().toString(),
			PAYMENT_KEY,
			RESERVATION_UID.toString(),
			AMOUNT,
			java.sql.Timestamp.from(NOW),
			reservationId,
			AMOUNT);
	}

	private boolean isCouponUsed() {
		return Boolean.TRUE.equals(jdbc.queryForObject(
			"SELECT used FROM member_coupon WHERE id = ?", Boolean.class, memberCouponId));
	}

	private Instant paymentAttemptConsumedAt() {
		java.sql.Timestamp consumedAt = jdbc.queryForObject(
			"SELECT payment_attempt_consumed_at FROM reservation WHERE id = ?",
			java.sql.Timestamp.class,
			reservationId);
		return consumedAt == null ? null : consumedAt.toInstant();
	}

	private void createOutboxFailureTrigger() {
		jdbc.execute("""
			CREATE TRIGGER task10_reject_outbox
			BEFORE INSERT ON outbox
			FOR EACH ROW
			SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced outbox failure'
			""");
	}

	private void createLedgerFailureTrigger() {
		jdbc.execute("""
			CREATE TRIGGER task10_reject_payment_ledger
			BEFORE INSERT ON payment_transaction
			FOR EACH ROW
			SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced ledger failure'
			""");
	}

	private void dropFailureTriggers() {
		jdbc.execute("DROP TRIGGER IF EXISTS task10_reject_outbox");
		dropLedgerFailureTrigger();
	}

	private void dropLedgerFailureTrigger() {
		jdbc.execute("DROP TRIGGER IF EXISTS task10_reject_payment_ledger");
	}

	private void clearFixtureRows() {
		jdbc.update("DELETE FROM payment_operation_resolution");
		jdbc.update("DELETE FROM payment_transaction");
		jdbc.update("DELETE FROM payment");
		jdbc.update("DELETE FROM payment_operation");
		jdbc.update("DELETE FROM reservation_history");
		jdbc.update("DELETE FROM outbox");
		jdbc.update("DELETE FROM member_coupon");
		jdbc.update("DELETE FROM accommodation_inventory_day");
		jdbc.update("DELETE FROM reservation");
		jdbc.update("DELETE FROM coupon");
		jdbc.update("DELETE FROM accommodation");
		jdbc.update("DELETE FROM member");
	}

	private void insertPendingReservationFixture() {
		jdbc.update(
			"""
				INSERT INTO member (email, nickname, role, status, updated_at, password, created_at)
				VALUES ('task10-owner@test.com', 'task10-owner', 'MEMBER', 'ACTIVE', NOW(6), 'synthetic-password-hash', NOW(6))
				""");
		ownerId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
		jdbc.update(
			"""
				INSERT INTO member (email, nickname, role, status, updated_at, password, created_at)
				VALUES ('task10-non-owner@test.com', 'task10-non-owner', 'MEMBER', 'ACTIVE', NOW(6), 'synthetic-password-hash', NOW(6))
				""");
		nonOwnerId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
		jdbc.update(
			"""
				INSERT INTO member (email, nickname, role, status, updated_at, password, created_at)
				VALUES ('task10-host@test.com', 'task10-host', 'MEMBER', 'ACTIVE', NOW(6), 'synthetic-password-hash', NOW(6))
				""");
		hostId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);

		jdbc.update(
			"""
				INSERT INTO accommodation (
				  member_id, check_in_time, check_out_time, accommodation_uid, updated_at, status, time_zone_id, currency, created_at
				) VALUES (?, '15:00:00', '11:00:00', UNHEX(REPLACE(?, '-', '')), NOW(6), 'DRAFT', 'UTC', 'KRW', NOW(6))
				""",
			hostId, ACCOMMODATION_UID.toString());
		long accommodationId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);

		jdbc.update("""
			INSERT INTO reservation (
			  reservation_uid, accommodation_id, guest_id, check_in_date, check_out_date,
			  check_in_at, check_out_at, time_zone_id, guest_count, total_price, discount_amount,
			  status, reservation_code, created_at, expires_at, updated_at, currency,
			  payment_attempt_required, payment_attempt_uid, payment_attempt_started_at
			) VALUES (
			  UNHEX(REPLACE(?, '-', '')), ?, ?, '2026-08-15', '2026-08-16',
			  '2026-08-15 15:00:00', '2026-08-16 11:00:00', 'UTC', 2, ?, 10000,
			  'PAYMENT_PENDING', 'TASK100001', NOW(6), '2026-08-14 00:01:00', NOW(6), 'KRW',
			  true, UNHEX(REPLACE(?, '-', '')), '2026-08-13 23:59:30'
			)
			""", RESERVATION_UID.toString(), accommodationId, ownerId, AMOUNT,
			PAYMENT_ATTEMPT_ID.toString());
		reservationId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);

		jdbc.update("""
			INSERT INTO accommodation_inventory_day (
			  accommodation_id, stay_date, state, reservation_id, hold_expires_at
			) VALUES (?, '2026-08-15', 'HOLD', ?, '2026-08-14 00:01:00')
			""", accommodationId, reservationId);

		jdbc.update("""
			INSERT INTO coupon (
			  promotion_id, event_date, discount_value, is_active, min_payment_price, usable_from, usable_until,
			  issue_start_at, issue_end_at, name, discount_type, total_quantity,
			  updated_at
			) VALUES (
			  ?, '2026-01-01', 10000, true, 0, '2026-01-01', '2027-01-01',
			  '2026-01-01', '2027-01-01', 'task10 coupon', 'FIXED_AMOUNT', 1,
			  NOW(6)
			)
			""", PromotionFixture.insert(jdbc));
		long couponId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);

		jdbc.update("""
			INSERT INTO member_coupon (
			  member_id, coupon_id, issue_number, issued_at, used, used_at, reservation_id, created_at, updated_at
			) VALUES (?, ?, 1, NOW(6), true, NOW(6), ?, NOW(6), NOW(6))
			""", ownerId, couponId, reservationId);
		memberCouponId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
	}

	private enum Outsider {
		HOST,
		OTHER_MEMBER
	}

	private record PersistenceSnapshot(
		long operationCount,
		PaymentOperationStatus operationStatus,
		Integer operationAttemptCount,
		Long operationVersion,
		LocalDateTime operationUpdatedAt,
		long reservationCount,
		ReservationStatus reservationStatus,
		LocalDateTime reservationUpdatedAt,
		long reservationHistoryCount,
		long paymentCount,
		long ledgerCount,
		long outboxCount) {
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class FlowTestConfiguration {
		@Bean
		AdjustableClock paymentOperationFlowClock() {
			return new AdjustableClock(NOW);
		}

		@Bean
		JsonMapper paymentOperationFlowObjectMapper() {
			return JsonMapper.builderWithJackson2Defaults()
				.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
		}

		@Bean
		PaymentOperationProperties paymentOperationFlowProperties() {
			return new PaymentOperationProperties(
				Duration.ofSeconds(30),
				Duration.ofSeconds(10),
				100,
				MAX_ATTEMPTS,
				RETRY_DELAY,
				RETRY_MAX_DELAY);
		}

		@Bean
		PaymentRetryBackoff paymentOperationFlowBackoff(PaymentOperationProperties properties) {
			return new PaymentRetryBackoff(
				properties.retryInitialDelay(), properties.retryMaxDelay());
		}

		@Bean
		ScriptedPaymentGateway paymentOperationFlowGateway() {
			return new ScriptedPaymentGateway();
		}

		@Bean
		OperatorAlertOutboxPublisher paymentOperationFlowAlertPublisher() {
			return org.mockito.Mockito.mock(OperatorAlertOutboxPublisher.class);
		}
	}

	static final class AdjustableClock extends Clock {
		private Instant instant;

		AdjustableClock(Instant instant) {
			this.instant = instant;
		}

		void set(Instant instant) {
			this.instant = instant;
		}

		void advance(Duration duration) {
			instant = instant.plus(duration);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return instant;
		}
	}

	static final class ScriptedPaymentGateway implements PaymentProviderGateway {
		private final Deque<PaymentGatewayResult> confirmations = new ArrayDeque<>();
		private final Deque<PaymentGatewayResult> inquiries = new ArrayDeque<>();
		private final Deque<PaymentGatewayResult> cancellations = new ArrayDeque<>();
		private final Deque<PaymentGatewayResult> cancellationInquiries = new ArrayDeque<>();
		private final List<GatewayInvocation> invocations = new ArrayList<>();
		private CountDownLatch confirmationEntered;
		private CountDownLatch confirmationRelease;

		void reset() {
			confirmations.clear();
			inquiries.clear();
			cancellations.clear();
			cancellationInquiries.clear();
			invocations.clear();
			confirmationEntered = null;
			confirmationRelease = null;
		}

		void blockNextConfirmation(CountDownLatch entered, CountDownLatch release) {
			confirmationEntered = entered;
			confirmationRelease = release;
		}

		void enqueueConfirm(PaymentGatewayResult result) {
			confirmations.addLast(result);
		}

		void enqueueInquiry(PaymentGatewayResult result) {
			inquiries.addLast(result);
		}

		void enqueueCancel(PaymentGatewayResult result) {
			cancellations.addLast(result);
		}

		void enqueueCancellationInquiry(PaymentGatewayResult result) {
			cancellationInquiries.addLast(result);
		}

		List<String> calls() {
			return invocations.stream().map(GatewayInvocation::method).toList();
		}

		List<GatewayInvocation> invocations() {
			return List.copyOf(invocations);
		}

		List<PaymentProviderCommand> confirmCommands() {
			return commandsFor("confirm");
		}

		List<PaymentProviderCommand> inquiryCommands() {
			return commandsFor("inquire");
		}

		@Override
		public PaymentGatewayResult confirm(PaymentProviderCommand command) {
			validate(command);
			awaitConfirmationRelease();
			invocations.add(new GatewayInvocation("confirm", command));
			return next(confirmations, "confirm");
		}

		private void awaitConfirmationRelease() {
			CountDownLatch entered = confirmationEntered;
			CountDownLatch release = confirmationRelease;
			confirmationEntered = null;
			confirmationRelease = null;
			if (entered == null || release == null) {
				return;
			}
			entered.countDown();
			try {
				if (!release.await(5, TimeUnit.SECONDS)) {
					throw new IllegalStateException("timed out waiting to release confirmation");
				}
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("confirmation worker interrupted", interrupted);
			}
		}

		@Override
		public PaymentGatewayResult inquireConfirmation(PaymentProviderCommand command) {
			validate(command);
			invocations.add(new GatewayInvocation("inquire", command));
			return next(inquiries, "inquire");
		}

		@Override
		public PaymentGatewayResult cancel(PaymentProviderCommand command) {
			validate(command);
			if (!"사용자 요청".equals(command.cancellationReason())) {
				throw new AssertionError("payment gateway received an uncorrelated cancellation reason");
			}
			invocations.add(new GatewayInvocation("cancel", command));
			return next(cancellations, "cancel");
		}

		@Override
		public PaymentGatewayResult inquireCancellation(PaymentProviderCommand command) {
			validate(command);
			if (!"사용자 요청".equals(command.cancellationReason())) {
				throw new AssertionError("payment gateway received an uncorrelated cancellation reason");
			}
			invocations.add(new GatewayInvocation("inquireCancel", command));
			return next(cancellationInquiries, "inquireCancel");
		}

		private List<PaymentProviderCommand> commandsFor(String method) {
			return invocations.stream()
				.filter(invocation -> invocation.method().equals(method))
				.map(GatewayInvocation::command)
				.toList();
		}

		private void validate(PaymentProviderCommand command) {
			if (!PAYMENT_KEY.equals(command.paymentKey())
				|| !RESERVATION_UID.toString().equals(command.orderId())
				|| command.amount() != AMOUNT
				|| command.operationUid() == null
				|| command.providerIdempotencyKey() == null) {
				throw new AssertionError("payment gateway received an uncorrelated command");
			}
		}

		private PaymentGatewayResult next(Deque<PaymentGatewayResult> results, String method) {
			PaymentGatewayResult result = results.pollFirst();
			if (result == null) {
				throw new AssertionError("unexpected gateway " + method + " call");
			}
			return result;
		}
	}

	private record GatewayInvocation(String method, PaymentProviderCommand command) {
	}
}
