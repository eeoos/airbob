package kr.kro.airbob.core.domain.payment;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.*;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentResponseDto;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.payment.repository.PaymentRepository;
import kr.kro.airbob.core.domain.payment.repository.PaymentTransactionRepository;
import kr.kro.airbob.core.domain.reservation.Reservation;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("PaymentQueryService 테스트")
class PaymentQueryServiceTest {

	private PaymentQueryService paymentQueryService;

	@Mock
	private PaymentRepository paymentRepository;

	@Mock
	private PaymentTransactionRepository paymentTransactionRepository;

	private UUID reservationUid;
	private Member guest;
	private Reservation reservation;
	private Payment payment;
	private Long memberId;
	private String paymentKey;
	private String orderId;

	@BeforeEach
	void setUp() {
		paymentQueryService = new PaymentQueryService(
			new PaymentReader(paymentRepository), new PaymentTransactionReader(paymentTransactionRepository));
		reservationUid = UUID.randomUUID();
		memberId = 1L;
		paymentKey = "pk_test_123";
		orderId = reservationUid.toString();

		guest = Member.builder()
			.id(memberId)
			.email("guest@test.com")
			.nickname("TestGuest")
			.build();

		reservation = Reservation.builder()
			.id(1L)
			.reservationUid(reservationUid)
			.reservationCode("ABC123")
			.totalPrice(100_000L)
			.guest(guest)
			.build();

		payment = Payment.builder()
			.id(2L)
			.paymentKey(paymentKey)
			.orderId(orderId)
			.amount(100_000L)
			.balanceAmount(100_000L)
			.method(PaymentMethod.CARD)
			.status(PaymentStatus.DONE)
			.approvedAt(Instant.parse("2026-08-17T00:00:00Z"))
			.reservation(reservation)
			.build();
	}

	@Nested
	@DisplayName("getPaymentByPaymentKey 테스트")
	class GetPaymentByPaymentKeyTest {

		@Test
		@DisplayName("결제키로 소유자의 결제 상세를 조회한다")
		void returnsOwnerPaymentDetail() {
			// given
			given(paymentRepository.findByPaymentKey(paymentKey))
				.willReturn(Optional.of(payment));

			// when
			PaymentResponseDto.PaymentInfo result = PaymentResponseDto.PaymentInfo
				.from(paymentQueryService.getPaymentByPaymentKey(paymentKey, memberId));

			// then
			assertThat(result).isNotNull();
		}

		@Test
		@DisplayName("Payment가 없으면 PAYMENT_NOT_FOUND로 거부한다")
		void throwsWhenPaymentMissing() {
			// given
			given(paymentRepository.findByPaymentKey(paymentKey))
				.willReturn(Optional.empty());

			// when & then
			assertThatThrownBy(() -> paymentQueryService.getPaymentByPaymentKey(paymentKey, memberId))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.PAYMENT_NOT_FOUND));
		}

		@Test
		@DisplayName("다른 회원의 결제는 없는 결제와 같은 PAYMENT_NOT_FOUND로 거부한다")
		void throwsWhenNotOwner() {
			// given
			Long wrongMemberId = 999L;

			given(paymentRepository.findByPaymentKey(paymentKey))
				.willReturn(Optional.of(payment));

			// when & then
			assertThatThrownBy(() -> paymentQueryService.getPaymentByPaymentKey(paymentKey, wrongMemberId))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.PAYMENT_NOT_FOUND));
		}

	}

	@Nested
	@DisplayName("getPaymentByOrderId 테스트")
	class GetPaymentByOrderIdTest {

		@Test
		@DisplayName("orderId로 소유자의 결제 상세를 조회한다")
		void returnsOwnerPaymentDetail() {
			// given
			given(paymentRepository.findByOrderId(orderId))
				.willReturn(Optional.of(payment));

			// when
			PaymentResponseDto.PaymentInfo result = PaymentResponseDto.PaymentInfo
				.from(paymentQueryService.getPaymentByOrderId(UUID.fromString(orderId), memberId));

			// then
			assertThat(result).isNotNull();
		}

		@Test
		@DisplayName("Payment가 없으면 PAYMENT_NOT_FOUND로 거부한다")
		void throwsWhenPaymentMissing() {
			// given
			given(paymentRepository.findByOrderId(orderId))
				.willReturn(Optional.empty());

			// when & then
			assertThatThrownBy(() -> paymentQueryService.getPaymentByOrderId(UUID.fromString(orderId), memberId))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.PAYMENT_NOT_FOUND));
		}

		@Test
		@DisplayName("다른 회원의 결제는 없는 결제와 같은 PAYMENT_NOT_FOUND로 거부한다")
		void throwsWhenNotOwner() {
			// given
			Long wrongMemberId = 999L;

			given(paymentRepository.findByOrderId(orderId))
				.willReturn(Optional.of(payment));

			// when & then
			assertThatThrownBy(() -> paymentQueryService.getPaymentByOrderId(UUID.fromString(orderId), wrongMemberId))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.PAYMENT_NOT_FOUND));
		}
	}
}
