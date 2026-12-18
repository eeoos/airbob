package kr.kro.airbob.core.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.api.controller.v1.member.response.MemberResponseDto;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentResponseDto;
import kr.kro.airbob.core.api.controller.v1.reservation.response.ReservationResponseDto;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.payment.PaymentQueryService;
import kr.kro.airbob.core.domain.payment.PaymentReader;
import kr.kro.airbob.core.domain.payment.PaymentTransactionReader;
import kr.kro.airbob.core.domain.payment.PaymentTransactionType;
import kr.kro.airbob.core.domain.payment.repository.PaymentRepository;
import kr.kro.airbob.core.domain.payment.repository.PaymentTransactionRepository;
import kr.kro.airbob.core.domain.reservation.repository.ReservationRepository;
import kr.kro.airbob.core.domain.review.ReviewReader;
import kr.kro.airbob.core.domain.review.ReviewStatus;
import kr.kro.airbob.core.domain.review.repository.ReviewRepository;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@ContainerDataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@ActiveProfiles("test")
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
@Import({JpaAuditingConfiguration.class, QueryDslConfiguration.class,
	ReservationPaymentReadQueryIntegrationTest.ReadTestConfiguration.class})
class ReservationPaymentReadQueryIntegrationTest {

	private static final UUID RESERVATION_UID = UUID.fromString("20000000-0000-4000-8000-000000000002");
	private static final Instant NOW = Instant.parse("2026-09-01T10:02:01Z");
	private static final long GUEST_ID = 20L;

	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private EntityManager entityManager;
	@Autowired
	private EntityManagerFactory entityManagerFactory;
	@Autowired
	private SqlCapture sqlCapture;
	@Autowired
	private ReservationRepository reservationRepository;
	@Autowired
	private PaymentRepository paymentRepository;
	@Autowired
	private PaymentTransactionRepository transactionRepository;
	@Autowired
	private ReviewRepository reviewRepository;
	@Autowired
	private ObjectMapper objectMapper;
	private ReservationQueryService service;

	@BeforeEach
	void fixture() {
		jdbc.update(
			"""
				INSERT INTO member (id, email, nickname, role, status, updated_at, password, created_at)
				VALUES (10, 'operation-owner@test.invalid', 'owner', 'MEMBER', 'ACTIVE', NOW(6), 'synthetic-password-hash', NOW(6)),
				       (20, 'reservation-guest@test.invalid', 'guest', 'MEMBER', 'ACTIVE', NOW(6), 'synthetic-password-hash', NOW(6))
				""");
		jdbc.update("""
			INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, updated_at)
			VALUES (30, 2, 0, 0, NOW(6))
			""");
		// 게시로 바꾸는 테스트가 주소만 더하면 되도록 주소 외 게시 필수 값을 갖춘 초안
		jdbc.update("""
			INSERT INTO accommodation (id, member_id, accommodation_uid, status, name, description, type,
				base_price, occupancy_policy_id, check_in_time, check_out_time, time_zone_id, updated_at,
				currency, created_at)
			VALUES (30, 10, UUID_TO_BIN(UUID()), 'DRAFT', '결제 조회 숙소', '설명', 'HOUSE',
				100000, 30, '15:00:00', '11:00:00', 'UTC', NOW(6), 'KRW', NOW(6))
			""");
		jdbc.update("""
			INSERT INTO reservation (id, reservation_uid, accommodation_id, guest_id,
				check_in_date, check_out_date, check_in_at, check_out_at, time_zone_id,
				guest_count, total_price, discount_amount, status, expires_at, created_at, updated_at, currency)
			VALUES (40, UUID_TO_BIN(?), 30, 20, '2026-09-02', '2026-09-03',
				'2026-09-02 15:00:00', '2026-09-03 11:00:00', 'UTC', 2, 100000, 0,
				'PAYMENT_PROCESSING', '2026-09-01 10:10:00', '2026-09-01 10:00:00',
				'2026-09-01 10:02:00', 'KRW')
			""", RESERVATION_UID.toString());
		service = new ReservationQueryService(new ReservationReader(reservationRepository),
			new ReviewReader(reviewRepository), mock(CursorPageInfoCreator.class), Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@ParameterizedTest
	@EnumSource(value = ReservationStatus.class, names = {"PAYMENT_PENDING", "PAYMENT_PROCESSING"})
	void pendingCardReservationDoesNotNeedPaymentInfo(ReservationStatus status) {
		jdbc.update("UPDATE reservation SET status = ? WHERE id = 40", status.name());
		Statistics statistics = prepareMeasurement();
		var detail = ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID));
		assertThat(detail.status()).isEqualTo(status);
		assertThat(detail.payment()).isNull();
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(sqlCapture.statements).noneMatch(sql -> sql.contains("payment_transaction"));
		assertThat(detail.paymentAllowed()).isEqualTo(status == ReservationStatus.PAYMENT_PENDING);
	}

	@Test
	void ignoresLegacyIssuanceRowsWithoutDeletingLedgerData() {
		jdbc.update("UPDATE reservation SET status = 'PAYMENT_PENDING' WHERE id = 40");
		insertTransaction(61, "VIRTUAL_ISSUED", null, null, "2026-09-01 10:00:00");
		insertTransaction(62, "FAIL", null, null, "2026-09-01 10:01:00");
		jdbc.update("UPDATE payment_transaction SET virtual_account_number = 'synthetic-account' WHERE id = 61");
		Statistics statistics = prepareMeasurement();

		assertThat(ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID)).payment()).isNull();
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(sqlCapture.statements).noneMatch(sql -> sql.contains("payment_transaction"));
		assertThat(transactionRepository.findById(61L).orElseThrow().getTransactionType())
			.isEqualTo(PaymentTransactionType.VIRTUAL_ISSUED);
		assertThat(transactionRepository.findById(61L).orElseThrow().getVirtualAccountNumber())
			.isEqualTo("synthetic-account");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_transaction", Long.class)).isEqualTo(2L);
	}

	@Test
	void guestKeepsOriginalAmountWhileFullPaymentApiKeepsAllCancellationHistory() throws Exception {
		jdbc.update("UPDATE reservation SET status = 'CANCELLED' WHERE id = 40");
		jdbc.update("""
			INSERT INTO payment (id, payment_uid, payment_key, order_id, amount, method, approved_at,
				created_at, reservation_id, status, balance_amount, updated_at)
			VALUES (50, UUID_TO_BIN(UUID()), 'synthetic-payment-key', ?, 100000, 'CARD',
				'2026-09-01 09:00:00', '2026-09-01 09:00:00', 40, 'CANCELED', 0, '2026-09-01 10:02:00')
			""", RESERVATION_UID.toString());
		insertTransaction(61, "CONFIRM", 50L, null, "2026-09-01 09:00:00");
		insertTransaction(62, "PARTIAL_CANCEL", 50L, 25000L, "2026-09-01 10:00:00");
		insertTransaction(63, "CANCEL", 50L, 75000L, "2026-09-01 10:01:00");
		insertTransaction(64, "VIRTUAL_ISSUED", null, null, "2026-09-01 08:00:00");
		Statistics statistics = prepareMeasurement();

		var payment = ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID)).payment();
		assertGuestQuery(statistics, false);
		assertThat(payment.totalAmount()).isEqualTo(100000L);
		assertThat(payment.method()).isEqualTo("카드");
		var fullPayment = PaymentResponseDto.PaymentInfo.from(new PaymentQueryService(
			new PaymentReader(paymentRepository), new PaymentTransactionReader(transactionRepository))
			.getPaymentByOrderId(RESERVATION_UID, GUEST_ID));
		assertThat(fullPayment.balanceAmount()).isZero();
		assertThat(fullPayment.cancels()).extracting(cancel -> cancel.cancelAmount()).containsExactly(25000L, 75000L);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_transaction", Long.class)).isEqualTo(4L);
		assertThat(objectMapper.readTree(objectMapper.writeValueAsString(payment)).has("virtual_account")).isFalse();
	}

	@Test
	void doesNotReadPaymentOrLedgerForAnotherGuestsReservation() {
		Statistics statistics = prepareMeasurement();
		assertThatThrownBy(() -> ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, 999L)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(sqlCapture.statements).noneMatch(sql -> sql.contains(" from payment"));
	}

	@ParameterizedTest
	@CsvSource({"DONE,100001", "PARTIAL_CANCELED,75001", "CANCELED,0"})
	void hostReadsOnlyOriginalPaymentAmountWithoutCancellationHistory(String status, long balanceAmount)
		throws Exception {
		jdbc.update("UPDATE reservation SET status = ? WHERE id = 40",
			"CANCELED".equals(status) ? "CANCELLED" : "CONFIRMED");
		insertPayment(100001L, balanceAmount, status);
		if (balanceAmount < 100001L) {
			insertTransaction(61, "PARTIAL_CANCEL", 50L, 25000L, "2026-09-01 10:00:00");
		}
		if (balanceAmount == 0L) {
			insertTransaction(62, "CANCEL", 50L, 75001L, "2026-09-01 10:01:00");
		}
		Statistics statistics = prepareMeasurement();

		var detail = ReservationResponseDto.HostDetail
			.from(service.getHostReservationDetail(RESERVATION_UID, 10L));

		assertThat(detail.payment().totalAmount()).isEqualTo(100001L);
		assertThat(objectMapper.readTree(objectMapper.writeValueAsString(detail.payment())))
			.isEqualTo(objectMapper.readTree("{\"total_amount\":100001}"));
		assertHostProjectionQuery(statistics);
	}

	@Test
	void hostKeepsMissingPaymentAndAddressWithoutReadingLegacyLedger() throws Exception {
		jdbc.update("UPDATE reservation SET status = 'EXPIRED' WHERE id = 40");
		insertTransaction(61, "VIRTUAL_ISSUED", null, null, "2026-09-01 10:00:00");
		jdbc.update("""
			INSERT INTO reservation (id, reservation_uid, accommodation_id, guest_id,
				check_in_date, check_out_date, check_in_at, check_out_at, time_zone_id,
				guest_count, total_price, discount_amount, status, expires_at, created_at, updated_at, currency)
			SELECT 41, UUID_TO_BIN('20000000-0000-4000-8000-000000000003'), accommodation_id, guest_id,
				check_in_date, check_out_date, check_in_at, check_out_at, time_zone_id,
				guest_count, total_price, discount_amount, 'CONFIRMED', expires_at, created_at, updated_at, currency
			FROM reservation WHERE id = 40
			""");
		jdbc.update("""
			INSERT INTO payment (id, payment_uid, payment_key, order_id, amount, method, approved_at,
				created_at, reservation_id, status, balance_amount, updated_at)
			VALUES (51, UUID_TO_BIN(UUID()), 'synthetic-other-payment', '20000000-0000-4000-8000-000000000003',
				200000, 'CARD', '2026-09-01 09:00:00', '2026-09-01 09:00:00', 41, 'DONE', 200000, NOW(6))
			""");
		Statistics statistics = prepareMeasurement();

		var detail = ReservationResponseDto.HostDetail
			.from(service.getHostReservationDetail(RESERVATION_UID, 10L));
		assertThat(detail.payment()).isNull();
		assertThat(objectMapper.readTree(objectMapper.writeValueAsString(detail.address())))
			.isEqualTo(objectMapper.readTree("""
				{"country":null,"state":null,"city":null,"district":null,"street":null,"detail":null,"postal_code":null}
				"""));
		assertHostProjectionQuery(statistics);
		statistics = prepareMeasurement();
		assertThat(ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID)).payment()).isNull();
		assertGuestQuery(statistics, false);
	}

	@Test
	void hostDistinguishesRecordedZeroPaymentFromMissingPayment() {
		jdbc.update("UPDATE reservation SET status = 'CONFIRMED' WHERE id = 40");
		insertPayment(0L, 0L, "DONE");
		Statistics statistics = prepareMeasurement();

		assertThat(ReservationResponseDto.HostDetail
			.from(service.getHostReservationDetail(RESERVATION_UID, 10L)).payment().totalAmount())
			.isZero();
		assertHostProjectionQuery(statistics);
	}

	@ParameterizedTest
	@ValueSource(longs = {GUEST_ID, 999L})
	void anotherMemberCannotReadHostDetail(long memberId) {
		jdbc.update("UPDATE reservation SET status = 'CONFIRMED' WHERE id = 40");
		insertPayment(100001L, 100001L, "DONE");
		Statistics statistics = prepareMeasurement();

		assertThatThrownBy(() -> ReservationResponseDto.HostDetail
			.from(service.getHostReservationDetail(RESERVATION_UID, memberId)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(statistics.getEntityLoadCount()).isZero();
	}

	@ParameterizedTest
	@EnumSource(value = ReservationStatus.class, names = {"PAYMENT_PENDING", "PAYMENT_PROCESSING"})
	@DisplayName("결제 대기·처리 중 예약은 호스트 목록처럼 상세에서도 없는 예약과 같은 404(R001)로 감춘다")
	void hidesUnpaidReservationFromHostDetail(ReservationStatus status) {
		jdbc.update("UPDATE reservation SET status = ? WHERE id = 40", status.name());
		Statistics statistics = prepareMeasurement();

		assertThatThrownBy(() -> ReservationResponseDto.HostDetail
			.from(service.getHostReservationDetail(RESERVATION_UID, 10L)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(statistics.getEntityLoadCount()).isZero();
	}

	@Test
	void hostGetsNotFoundForUnknownReservation() {
		Statistics statistics = prepareMeasurement();

		assertThatThrownBy(() -> ReservationResponseDto.HostDetail
			.from(service.getHostReservationDetail(UUID.randomUUID(), 10L)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(statistics.getEntityLoadCount()).isZero();
	}

	@Test
	void hostProjectionPreservesFullJsonContractAndReservationTimeZone() throws Exception {
		jdbc.update("""
			INSERT INTO address (id, country, state, city, district, street, detail, postal_code,
				updated_at, latitude, longitude)
			VALUES (31, '미국', 'New York', 'New York', 'Manhattan', 'Test Street', 'Unit 1', '10001',
				NOW(6), 37.5665, 126.978)
			""");
		jdbc.update("""
			UPDATE accommodation SET name = '호스트 계약 숙소', address_id = 31,
				thumbnail_url = '/contract/stay.jpg', time_zone_id = 'Asia/Seoul' WHERE id = 30
			""");
		jdbc.update("""
			UPDATE member SET nickname = '테스트 게스트', thumbnail_image_url = '/contract/guest.jpg' WHERE id = 20
			""");
		jdbc.update("""
			UPDATE reservation SET reservation_code = 'HOST-2026', status = 'CONFIRMED',
				created_at = '2026-09-01 00:00:00', check_in_date = '2026-11-01', check_out_date = '2026-11-03',
				check_in_at = '2026-11-01 04:00:00', check_out_at = '2026-11-03 05:00:00',
				time_zone_id = 'America/New_York', message = '늦은 체크인' WHERE id = 40
			""");
		insertPayment(100001L, 100001L, "DONE");
		Statistics statistics = prepareMeasurement();

		var detail = ReservationResponseDto.HostDetail
			.from(service.getHostReservationDetail(RESERVATION_UID, 10L));

		try (var fixture = new ClassPathResource("contracts/host-reservation-stay-payment.json").getInputStream()) {
			ObjectNode expected = (ObjectNode)objectMapper.readTree(fixture);
			expected.put("reservation_uid", RESERVATION_UID.toString()).put("request_message", "늦은 체크인");
			((ObjectNode)expected.get("accommodation")).put("id", 30).put("thumbnail_url", "/contract/stay.jpg");
			((ObjectNode)expected.get("guest")).put("thumbnail_image_url", "/contract/guest.jpg");
			((ObjectNode)expected.get("address")).put("district", "Manhattan").put("detail", "Unit 1");
			assertThat(objectMapper.readTree(objectMapper.writeValueAsString(detail))).isEqualTo(expected);
		}
		assertHostProjectionQuery(statistics);
	}

	@ParameterizedTest
	@ValueSource(strings = {"DELETED", "DORMANT"})
	@DisplayName("상대 회원이 활성이 아니어도 확정 예약의 게스트·호스트 상세는 그 예약과 상대의 원래 닉네임·사진을 보여 준다")
	void showsInactiveCounterpartWithOriginalProfile(String status) {
		jdbc.update("UPDATE reservation SET status = 'CONFIRMED' WHERE id = 40");
		jdbc.update("UPDATE member SET thumbnail_image_url = CONCAT('/contract/', nickname, '.jpg')");

		jdbc.update("UPDATE member SET status = ? WHERE id = 10", status);
		var guestView = ReservationResponseDto.GuestDetail.from(
			service.getMyReservationDetail(RESERVATION_UID, GUEST_ID));
		assertThat(guestView.status()).isEqualTo(ReservationStatus.CONFIRMED);
		assertThat(guestView.host()).isEqualTo(new MemberResponseDto.MemberInfo("owner", "/contract/owner.jpg"));
		assertThat(jdbc.queryForObject("SELECT member_id FROM accommodation WHERE id = 30", Long.class))
			.isEqualTo(10L);

		jdbc.update("UPDATE member SET status = 'ACTIVE' WHERE id = 10");
		jdbc.update("UPDATE member SET status = ? WHERE id = 20", status);
		var hostView = ReservationResponseDto.HostDetail.from(service.getHostReservationDetail(RESERVATION_UID, 10L));
		assertThat(hostView.status()).isEqualTo(ReservationStatus.CONFIRMED);
		assertThat(hostView.guest()).isEqualTo(new MemberResponseDto.MemberInfo("guest", "/contract/guest.jpg"));
	}

	@Test
	void guestPreservesFullContractWithPaymentCancellationsAndReservationTimeZone() throws Exception {
		jdbc.update("""
			INSERT INTO address (id, country, state, city, district, street, detail, postal_code,
				latitude, longitude, updated_at)
			VALUES (31, '미국', 'New York', 'New York', 'Manhattan', 'Test Street', 'Unit 1', '10001',
				40.7, -74.0, NOW(6))
			""");
		jdbc.update("""
			UPDATE accommodation SET name = '게스트 계약 숙소', address_id = 31, status = 'PUBLISHED',
				thumbnail_url = '/contract/stay.jpg', time_zone_id = 'Asia/Seoul' WHERE id = 30
			""");
		jdbc.update("""
			UPDATE member SET nickname = '테스트 호스트', thumbnail_image_url = '/contract/host.jpg' WHERE id = 10
			""");
		jdbc.update("""
			UPDATE reservation SET reservation_code = 'GUEST-2026', status = 'CANCELLATION_FAILED',
				created_at = '2026-09-01 00:00:00', check_in_date = '2026-11-01', check_out_date = '2026-11-03',
				check_in_at = '2026-11-01 04:00:00', check_out_at = '2026-11-03 05:00:00',
				time_zone_id = 'America/New_York', message = '늦은 체크인' WHERE id = 40
			""");
		insertPayment(100001L, 75001L, "PARTIAL_CANCELED");
		insertTransaction(61, "CONFIRM", 50L, null, "2026-09-01 09:00:00");
		insertTransaction(62, "PARTIAL_CANCEL", 50L, 25000L, "2026-09-01 10:00:00");
		insertTransaction(63, "FAIL", 50L, null, "2026-09-01 10:01:00");
		Statistics statistics = prepareMeasurement();

		var detail = ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID));

		try (var fixture = new ClassPathResource("contracts/guest-reservation-detail-payment.json").getInputStream()) {
			assertThat(objectMapper.readTree(objectMapper.writeValueAsString(detail)))
				.isEqualTo(objectMapper.readTree(fixture));
		}
		assertGuestQuery(statistics, false);
	}

	@ParameterizedTest
	@CsvSource({"-1,EXPIRED,false", "0,EXPIRED,false", "1,PAYMENT_PENDING,true"})
	void guestUsesExactHoldBoundaryWithoutUpdatingStoredStatus(long expiryOffsetMicros,
		ReservationStatus expectedStatus, boolean paymentAllowed) {
		Instant expiry = NOW.plus(expiryOffsetMicros, ChronoUnit.MICROS);
		jdbc.update("UPDATE reservation SET status = 'PAYMENT_PENDING', expires_at = ? WHERE id = 40",
			java.sql.Timestamp.from(expiry));
		Statistics statistics = prepareMeasurement();

		var detail = ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID));

		assertThat(detail.status()).isEqualTo(expectedStatus);
		assertThat(detail.paymentAllowed()).isEqualTo(paymentAllowed);
		assertThat(detail.holdExpiresAt()).isEqualTo(expiry);
		assertThat(detail.serverTime()).isEqualTo(NOW);
		assertGuestQuery(statistics, false);
		assertThat(jdbc.queryForObject("SELECT status FROM reservation WHERE id = 40", String.class))
			.isEqualTo("PAYMENT_PENDING");
	}

	@ParameterizedTest
	@EnumSource(value = ReservationStatus.class, names = "PAYMENT_PENDING", mode = EnumSource.Mode.EXCLUDE)
	void guestNeverExpiresOtherStatesOrExposesTheirOldHold(ReservationStatus status) {
		jdbc.update("UPDATE reservation SET status = ?, expires_at = '2026-08-01 00:00:00' WHERE id = 40",
			status.name());
		Statistics statistics = prepareMeasurement();

		var detail = ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID));

		assertThat(detail.status()).isEqualTo(status);
		assertThat(detail.paymentAllowed()).isFalse();
		assertThat(detail.holdExpiresAt()).isNull();
		assertGuestQuery(statistics, false);
	}

	@ParameterizedTest
	@EnumSource(ReservationStatus.class)
	@DisplayName("게스트 상세의 전체 주소·우편번호·좌표는 결제가 끝나고 숙박이 살아 있는 예약에만 주고, 그 밖에는 요약 주소만 준다")
	void showsFullAddressOnlyForActiveReservation(ReservationStatus status) throws Exception {
		jdbc.update("""
			INSERT INTO address (id, country, state, city, district, street, detail, postal_code,
				latitude, longitude, updated_at)
			VALUES (31, '대한민국', '서울특별시', '서울', '마포구', '월드컵북로 1', '101호', '03900',
				37.5, 126.9, NOW(6))
			""");
		jdbc.update("UPDATE accommodation SET address_id = 31 WHERE id = 30");
		jdbc.update("UPDATE reservation SET status = ? WHERE id = 40", status.name());
		boolean fullAddressVisible = Set.of(ReservationStatus.CONFIRMED, ReservationStatus.CANCELLATION_PENDING,
			ReservationStatus.CANCELLATION_FAILED).contains(status);

		var detail = ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID));

		assertThat(objectMapper.readTree(objectMapper.writeValueAsString(detail.address())))
			.isEqualTo(objectMapper.readTree(fullAddressVisible
				? """
					{"country":"대한민국","state":"서울특별시","city":"서울","district":"마포구",
					"street":"월드컵북로 1","detail":"101호","postal_code":"03900"}
					"""
				: """
					{"country":"대한민국","state":"서울특별시","city":"서울","district":"마포구",
					"street":null,"detail":null,"postal_code":null}
					"""));
		assertThat(objectMapper.readTree(objectMapper.writeValueAsString(detail.coordinate())))
			.isEqualTo(objectMapper.readTree(fullAddressVisible
				? "{\"latitude\":37.5,\"longitude\":126.9}"
				: "{\"latitude\":null,\"longitude\":null}"));
	}

	@Test
	void guestDoesNotAllowPaymentForZeroPriceAndKeepsNullAddressCoordinates() {
		jdbc.update("UPDATE reservation SET status = 'PAYMENT_PENDING', total_price = 0 WHERE id = 40");
		Statistics statistics = prepareMeasurement();

		var detail = ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID));

		assertThat(detail.paymentAllowed()).isFalse();
		assertThat(detail.payment()).isNull();
		assertThat(detail.coordinate().latitude()).isNull();
		assertThat(detail.coordinate().longitude()).isNull();
		assertThat(detail.address().country()).isNull();
		assertGuestQuery(statistics, false);
	}

	@ParameterizedTest
	@CsvSource({"CONFIRMED,-1,true", "CONFIRMED,0,true", "CONFIRMED,1,false",
		"CANCELLATION_FAILED,0,true", "CANCELLATION_PENDING,0,false", "CANCELLED,0,false"})
	void guestReviewPermissionUsesStoredCheckoutAndStatus(ReservationStatus status, long checkoutOffsetMicros,
		boolean canWriteReview) {
		publishAccommodation();
		jdbc.update("UPDATE reservation SET status = ?, check_out_at = ? WHERE id = 40", status.name(),
			java.sql.Timestamp.from(NOW.plus(checkoutOffsetMicros, ChronoUnit.MICROS)));
		Statistics statistics = prepareMeasurement();

		assertThat(ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID)).canWriteReview())
			.isEqualTo(canWriteReview);
		assertGuestQuery(statistics, canWriteReview);
	}

	@ParameterizedTest
	@EnumSource(ReviewStatus.class)
	void onlyPublishedReviewByThisGuestPreventsAnotherReview(ReviewStatus status) {
		publishAccommodation();
		jdbc.update("UPDATE reservation SET status = 'CONFIRMED', check_out_at = ? WHERE id = 40",
			java.sql.Timestamp.from(NOW));
		jdbc.update("""
			INSERT INTO review (id, accommodation_id, member_id, rating, content, status, created_at, updated_at)
			VALUES (70, 30, 20, 5, '본인 후기', ?, NOW(6), NOW(6)),
			       (71, 30, 10, 4, '다른 회원 후기', 'PUBLISHED', NOW(6), NOW(6))
			""", status.name());
		Statistics statistics = prepareMeasurement();

		assertThat(ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID)).canWriteReview())
			.isEqualTo(status != ReviewStatus.PUBLISHED);
		assertGuestQuery(statistics, true);
	}

	@ParameterizedTest
	@EnumSource(value = AccommodationStatus.class, names = "PUBLISHED", mode = EnumSource.Mode.EXCLUDE)
	@DisplayName("게시되지 않은 숙소의 예약도 상세를 읽고, 리뷰는 작성 API와 같이 게시 중단 숙소에만 쓸 수 있다")
	void readsUnpublishedStayAndAllowsReviewOnlyWhenSuspended(AccommodationStatus status) {
		jdbc.update("UPDATE accommodation SET status = ? WHERE id = 30", status.name());
		jdbc.update("UPDATE reservation SET status = 'CONFIRMED', check_out_at = ? WHERE id = 40",
			java.sql.Timestamp.from(NOW));
		Statistics statistics = prepareMeasurement();

		boolean reviewable = status == AccommodationStatus.UNPUBLISHED;
		assertThat(ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID)).canWriteReview())
			.isEqualTo(reviewable);
		assertGuestQuery(statistics, reviewable);
	}

	@ParameterizedTest
	@ValueSource(longs = {10L, 999L})
	void guestDetailRejectsHostAndOtherMembersBeforeReadingCancellationHistory(long memberId) {
		insertPayment(100000L, 0L, "CANCELED");
		insertTransaction(61, "CANCEL", 50L, 100000L, "2026-09-01 10:00:00");
		Statistics statistics = prepareMeasurement();

		assertThatThrownBy(() -> ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, memberId)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(sqlCapture.statements).noneMatch(sql -> sql.contains("payment_transaction"));
	}

	@Test
	void guestGetsNotFoundForUnknownReservation() {
		Statistics statistics = prepareMeasurement();
		assertThatThrownBy(() -> ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(UUID.randomUUID(), GUEST_ID)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
	}

	@ParameterizedTest
	@CsvSource({"DONE,100001", "PARTIAL_CANCELED,75001", "CANCELED,0"})
	void guestDisplaysOriginalAmountForEachPaymentStatusWithoutReadingLedger(String status, long balanceAmount) {
		insertPayment(100001L, balanceAmount, status);
		insertTransaction(61, "CANCEL", 50L, 100001L - balanceAmount, "2026-09-01 10:00:00");
		Statistics statistics = prepareMeasurement();

		var payment = ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID)).payment();

		assertThat(payment.totalAmount()).isEqualTo(100001L);
		assertThat(payment.status().name()).isEqualTo(status);
		assertGuestQuery(statistics, false);
	}

	@Test
	void guestDistinguishesRecordedZeroPaymentFromMissingPayment() throws Exception {
		insertPayment(0L, 0L, "DONE");
		Statistics statistics = prepareMeasurement();

		var payment = ReservationResponseDto.GuestDetail
			.from(service.getMyReservationDetail(RESERVATION_UID, GUEST_ID)).payment();

		assertThat(payment.totalAmount()).isZero();
		assertThat(payment.approvedAt()).isEqualTo(Instant.parse("2026-09-01T09:00:00Z"));
		assertThat(objectMapper.readTree(objectMapper.writeValueAsString(payment)))
			.isEqualTo(objectMapper.readTree(
				"{\"method\":\"카드\",\"total_amount\":0,\"status\":\"DONE\",\"approved_at\":\"2026-09-01T09:00:00Z\"}"));
		assertGuestQuery(statistics, false);
	}

	private void assertGuestQuery(Statistics statistics, boolean checksReview) {
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1 + (checksReview ? 1 : 0));
		assertThat(statistics.getEntityLoadCount()).isZero();
		String sql = sqlCapture.statements.getFirst();
		assertThat(sql.substring("select ".length(), sql.indexOf(" from ")).split(",")).hasSize(32);
		assertThat(sql).contains("left join payment ")
			.doesNotContain(".payment_key", ".balance_amount", ".password", ".email", ".description", ".updated_at");
		assertThat(sqlCapture.statements).noneMatch(statement -> statement.contains("payment_transaction"));
		assertThat(sqlCapture.statements.stream().filter(statement -> statement.contains(" from review ")))
			.hasSize(checksReview ? 1 : 0);
	}

	private void assertHostProjectionQuery(Statistics statistics) {
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(statistics.getEntityLoadCount()).isZero();
		assertThat(sqlCapture.statements).hasSize(1);
		String sql = sqlCapture.statements.getFirst();
		assertThat(sql.substring("select ".length(), sql.indexOf(" from ")).split(",")).hasSize(22);
		assertThat(sql).contains("left join payment ")
			.doesNotContain("payment_transaction", ".payment_key", ".balance_amount", ".description",
				".latitude", ".longitude", ".updated_at", ".expires_at", ".total_price", ".discount_amount", ".email");
	}

	private void publishAccommodation() {
		jdbc.update("""
			INSERT INTO address (id, country, city, street, postal_code, latitude, longitude, updated_at)
			VALUES (31, '대한민국', '서울', '양화로', '04000', 37.5, 127.0, NOW(6))
			""");
		jdbc.update("UPDATE accommodation SET status = 'PUBLISHED', address_id = 31 WHERE id = 30");
	}

	private void insertPayment(long amount, long balanceAmount, String status) {
		jdbc.update("""
			INSERT INTO payment (id, payment_uid, payment_key, order_id, amount, method, approved_at,
				created_at, reservation_id, status, balance_amount, updated_at)
			VALUES (50, UUID_TO_BIN(UUID()), 'synthetic-payment-key', ?, ?, 'CARD',
				'2026-09-01 09:00:00', '2026-09-01 09:00:00', 40, ?, ?, '2026-09-01 10:02:00')
			""", RESERVATION_UID.toString(), amount, status, balanceAmount);
	}

	private void insertTransaction(long id, String type, Long paymentId, Long cancelAmount, String createdAt) {
		jdbc.update("""
			INSERT INTO payment_transaction (id, reservation_id, payment_id, transaction_type, order_id,
				cancel_amount, cancel_reason, canceled_at, created_at, updated_at)
			VALUES (?, 40, ?, ?, ?, ?, '사용자 요청', ?, ?, ?)
			""", id, paymentId, type, RESERVATION_UID.toString(), cancelAmount, createdAt, createdAt, createdAt);
	}

	private Statistics prepareMeasurement() {
		entityManager.flush();
		entityManager.clear();
		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		statistics.clear();
		sqlCapture.statements.clear();
		return statistics;
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class ReadTestConfiguration {
		@Bean
		Clock clock() {
			return Clock.fixed(NOW, ZoneOffset.UTC);
		}

		@Bean
		SqlCapture sqlCapture() {
			return new SqlCapture();
		}

		@Bean
		HibernatePropertiesCustomizer statementInspector(SqlCapture capture) {
			return properties -> properties.put("hibernate.session_factory.statement_inspector", capture);
		}
	}

	static class SqlCapture implements StatementInspector {
		private final List<String> statements = new ArrayList<>();

		@Override
		public String inspect(String sql) {
			statements.add(sql.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT).trim());
			return sql;
		}
	}
}
