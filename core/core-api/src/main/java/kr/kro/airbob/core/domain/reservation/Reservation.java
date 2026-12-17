package kr.kro.airbob.core.domain.reservation;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.reservation.policy.ReservationHoldPolicy;
import kr.kro.airbob.core.domain.reservation.policy.ReservationStayPricePolicy;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.persistence.BaseEntity;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

@Entity
@Getter
@SuperBuilder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Reservation extends BaseEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@JdbcTypeCode(SqlTypes.BINARY)
	@Column(nullable = false, unique = true, columnDefinition = "BINARY(16)")
	private UUID reservationUid;

	@Column(length = 10, unique = true)
	private String reservationCode;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "accommodation_id", nullable = false)
	private Accommodation accommodation;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "guest_id", nullable = false)
	private Member guest;

	@Column(nullable = false)
	private LocalDate checkInDate;

	@Column(nullable = false)
	private LocalDate checkOutDate;

	@Column(nullable = false)
	private Instant checkInAt;

	@Column(nullable = false)
	private Instant checkOutAt;

	@Column(nullable = false, length = 64)
	private String timeZoneId;

	// todo: 숙박하는 세부 정보를 넣어야 함
	// 성인, 어린이, 유아, 펫
	@Column(nullable = false)
	private Integer guestCount;

	@Column(nullable = false)
	private Long totalPrice;

	// 적용된 쿠폰 할인액 (없으면 0)
	@Builder.Default
	@Column(nullable = false)
	private Long discountAmount = 0L;

	@Column(length = 3)
	private String currency;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private ReservationStatus status;

	// 예전 500자 저장 계약 유지
	// 공개 체크아웃 API의 입력 한도는 255자
	@Column(length = 500)
	private String message;

	@Column(nullable = false)
	private Instant expiresAt;

	@Builder.Default
	@Column(nullable = false)
	private boolean paymentAttemptRequired = false;

	@JdbcTypeCode(SqlTypes.BINARY)
	@Column(unique = true, columnDefinition = "BINARY(16)")
	private UUID paymentAttemptUid;

	private Instant paymentAttemptStartedAt;

	private Instant paymentAttemptConsumedAt;

	@PrePersist
	protected void onCreate() {
		if (this.reservationUid == null) {
			this.reservationUid = UUID.randomUUID();
		}
	}

	public static Reservation createPendingReservation(Accommodation accommodation, Member guest,
		ReservationCreateCommand request, String reservationCode, Instant now) {
		return createPendingReservation(
			accommodation,
			guest,
			request,
			reservationCode,
			now,
			ReservationHoldPolicy.defaultPolicy());
	}

	public static Reservation createPendingReservation(Accommodation accommodation, Member guest,
		ReservationCreateCommand request, String reservationCode, Instant now,
		ReservationHoldPolicy holdPolicy) {
		ReservationStayPricePolicy.StayPrice stayPrice = ReservationStayPricePolicy.calculate(
			accommodation.getBasePrice(), request.checkInDate(), request.checkOutDate());
		return createPendingReservation(
			accommodation,
			guest,
			request,
			reservationCode,
			now,
			holdPolicy,
			stayPrice,
			accommodation.bookingCurrency());
	}

	public static Reservation createPendingReservation(Accommodation accommodation, Member guest,
		ReservationCreateCommand request, String reservationCode, Instant now,
		ReservationHoldPolicy holdPolicy, ReservationStayPricePolicy.StayPrice stayPrice,
		String currency) {

		ZoneId timeZone = ZoneId.of(accommodation.getTimeZoneId());
		Instant checkInAt = resolveStayInstant(
			request.checkInDate(), accommodation.getCheckInTime(), timeZone);
		Instant checkOutAt = resolveStayInstant(
			request.checkOutDate(), accommodation.getCheckOutTime(), timeZone);
		return Reservation.builder()
			.accommodation(accommodation)
			.guest(guest)
			.checkInDate(request.checkInDate())
			.checkOutDate(request.checkOutDate())
			.checkInAt(checkInAt)
			.checkOutAt(checkOutAt)
			.timeZoneId(timeZone.getId())
			.guestCount(request.guestCount())
			.totalPrice(stayPrice.subtotal())
			.currency(currency)
			.status(ReservationStatus.PAYMENT_PENDING)
			.message(request.requestMessage())
			.expiresAt(holdPolicy.expiresAtFrom(now))
			.reservationCode(reservationCode)
			.build();
	}

	public static Instant resolveCheckInAt(Accommodation accommodation, LocalDate checkInDate) {
		ZoneId timeZone = ZoneId.of(accommodation.getTimeZoneId());
		return resolveStayInstant(checkInDate, accommodation.getCheckInTime(), timeZone);
	}

	public static Instant resolveCheckOutAt(Accommodation accommodation, LocalDate checkOutDate) {
		ZoneId timeZone = ZoneId.of(accommodation.getTimeZoneId());
		return resolveStayInstant(checkOutDate, accommodation.getCheckOutTime(), timeZone);
	}

	/**
	 * 숙소 현지 날짜·시각의 시점
	 * 시간대 전환으로 없는 현지 시각이면 빈 값, 두 번 있는 현지 시각이면 앞선 오프셋의 시점
	 * 견적·체크아웃과 예약 달력이 같은 규칙을 쓰도록 공용
	 */
	public static Optional<Instant> findStayInstant(LocalDate date, java.time.LocalTime time, ZoneId timeZone) {
		LocalDateTime localDateTime = date.atTime(time);
		List<ZoneOffset> validOffsets = timeZone.getRules().getValidOffsets(localDateTime);
		if (validOffsets.isEmpty()) {
			return Optional.empty();
		}
		return Optional.of(localDateTime.toInstant(validOffsets.getFirst()));
	}

	private static Instant resolveStayInstant(LocalDate date, java.time.LocalTime time, ZoneId timeZone) {
		return findStayInstant(date, time, timeZone)
			.orElseThrow(() -> new CoreException(ErrorType.RESERVATION_LOCAL_TIME_INVALID));
	}

	// 쿠폰 할인 적용 — 할인액을 기록하고 결제 금액을 차감
	public void applyDiscount(long discount) {
		if (discount <= 0) {
			return;
		}
		long applied = Math.min(discount, this.totalPrice);
		this.discountAmount = applied;
		this.totalPrice -= applied;
	}

	public void confirm() {
		if (this.status != ReservationStatus.PAYMENT_PROCESSING) {
			throw new CoreException(ErrorType.CANNOT_CONFIRM_RESERVATION);
		}
		this.status = ReservationStatus.CONFIRMED;
	}

	public void confirmComplimentary() {
		if (this.status != ReservationStatus.PAYMENT_PENDING || requiresPayment()) {
			throw new CoreException(ErrorType.CANNOT_CONFIRM_RESERVATION);
		}
		this.status = ReservationStatus.CONFIRMED;
	}

	public boolean requiresPayment() {
		return !Long.valueOf(0L).equals(this.totalPrice);
	}

	public ReservationStatus effectiveStatus(Instant now) {
		return effectiveStatus(this.status, this.expiresAt, now);
	}

	public static ReservationStatus effectiveStatus(ReservationStatus status, Instant expiresAt, Instant now) {
		if (status == ReservationStatus.PAYMENT_PENDING && !expiresAt.isAfter(now)) {
			return ReservationStatus.EXPIRED;
		}
		return status;
	}

	public boolean isPaymentAllowedAt(Instant now) {
		return isPaymentAllowedAt(this.status, this.totalPrice, this.expiresAt, now);
	}

	public static boolean isPaymentAllowedAt(ReservationStatus status, Long totalPrice, Instant expiresAt,
		Instant now) {
		return status == ReservationStatus.PAYMENT_PENDING
			&& !Long.valueOf(0L).equals(totalPrice)
			&& expiresAt.isAfter(now);
	}

	public boolean startPayment(Instant now) {
		if (this.status != ReservationStatus.PAYMENT_PENDING || isExpiredAt(now)) {
			return false;
		}
		this.status = ReservationStatus.PAYMENT_PROCESSING;
		return true;
	}

	public void requirePaymentAttempt() {
		if (this.status != ReservationStatus.PAYMENT_PENDING || !requiresPayment()) {
			throw new CoreException(ErrorType.RESERVATION_PAYMENT_ATTEMPT_NOT_ALLOWED);
		}
		this.paymentAttemptRequired = true;
	}

	public void issuePaymentAttempt(UUID paymentAttemptUid, Instant startedAt) {
		if (!this.paymentAttemptRequired
			|| this.status != ReservationStatus.PAYMENT_PENDING
			|| !requiresPayment()
			|| this.paymentAttemptUid != null) {
			throw new CoreException(ErrorType.RESERVATION_PAYMENT_ATTEMPT_NOT_ALLOWED);
		}
		this.paymentAttemptUid = Objects.requireNonNull(paymentAttemptUid);
		this.paymentAttemptStartedAt = Objects.requireNonNull(startedAt);
	}

	public void validatePaymentAttempt(UUID paymentAttemptUid) {
		if (this.paymentAttemptUid == null
			|| !this.paymentAttemptUid.equals(paymentAttemptUid)) {
			throw new CoreException(ErrorType.RESERVATION_PAYMENT_ATTEMPT_INVALID);
		}
	}

	public boolean consumePaymentAttempt(UUID paymentAttemptUid, Instant consumedAt) {
		validatePaymentAttempt(paymentAttemptUid);
		if (this.paymentAttemptConsumedAt != null) {
			return false;
		}
		Instant consumed = Objects.requireNonNull(consumedAt);
		if (consumed.isBefore(this.paymentAttemptStartedAt)) {
			throw new CoreException(ErrorType.RESERVATION_PAYMENT_ATTEMPT_INVALID);
		}
		this.paymentAttemptConsumedAt = consumed;
		return true;
	}

	public boolean isExpiredAt(Instant now) {
		return !this.expiresAt.isAfter(now);
	}

	/** 날짜 재고를 점유한 예약인지, 결제가 끝난 유효 예약·결제 중·만료 전 결제 대기 */
	public boolean occupiesInventoryAt(Instant now) {
		return this.status.isActiveReservation()
			|| this.status == ReservationStatus.PAYMENT_PROCESSING
			|| (this.status == ReservationStatus.PAYMENT_PENDING && !isExpiredAt(now));
	}

	public boolean matchesPaymentRequest(UUID orderId, long amount) {
		return Objects.equals(this.reservationUid, orderId)
			&& Objects.equals(this.totalPrice, amount);
	}

	public boolean belongsToGuest(Long memberId) {
		return this.guest != null && Objects.equals(this.guest.getId(), memberId);
	}

	public void expire() {
		if (this.status != ReservationStatus.PAYMENT_PENDING
			&& this.status != ReservationStatus.PAYMENT_PROCESSING) {
			throw new CoreException(ErrorType.CANNOT_EXPIRE_RESERVATION);
		}
		this.status = ReservationStatus.EXPIRED;
	}

	public void expireAfterFinalPaymentDecline() {
		if (this.status != ReservationStatus.PAYMENT_PROCESSING) {
			throw new CoreException(ErrorType.CANNOT_EXPIRE_RESERVATION);
		}
		this.status = ReservationStatus.EXPIRED;
	}

	public boolean requestCancellation() {
		if (this.status == ReservationStatus.CANCELLATION_PENDING) {
			return false;
		}
		if (this.status != ReservationStatus.CONFIRMED
			&& this.status != ReservationStatus.CANCELLATION_FAILED) {
			throw new CoreException(ErrorType.CANNOT_CANCEL_RESERVATION);
		}
		this.status = ReservationStatus.CANCELLATION_PENDING;
		return true;
	}

	public boolean cancelComplimentary() {
		if (this.status == ReservationStatus.CANCELLED) {
			return false;
		}
		if (this.status != ReservationStatus.CONFIRMED || requiresPayment()) {
			throw new CoreException(ErrorType.CANNOT_CANCEL_RESERVATION);
		}
		this.status = ReservationStatus.CANCELLED;
		return true;
	}

	public boolean completeCancellation() {
		if (this.status == ReservationStatus.CANCELLED) {
			return false;
		}
		if (this.status != ReservationStatus.CANCELLATION_PENDING) {
			throw new CoreException(ErrorType.CANNOT_CANCEL_RESERVATION);
		}
		this.status = ReservationStatus.CANCELLED;
		return true;
	}

	public boolean failCancellation() {
		if (this.status == ReservationStatus.CANCELLATION_FAILED) {
			return false;
		}
		if (this.status != ReservationStatus.CANCELLATION_PENDING) {
			throw new CoreException(ErrorType.CANNOT_CANCEL_RESERVATION);
		}
		this.status = ReservationStatus.CANCELLATION_FAILED;
		return true;
	}

}
