package kr.kro.airbob.core.api.controller.v1.reservation;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.payment.request.PaymentRequestDto;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponseDto.Cancellation;
import kr.kro.airbob.core.api.controller.v1.reservation.request.ReservationRequestDto;
import kr.kro.airbob.core.api.controller.v1.reservation.response.ReservationResponseDto;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.payment.PaymentCancellationCommandService;
import kr.kro.airbob.core.domain.reservation.ReservationCheckoutService;
import kr.kro.airbob.core.domain.reservation.ReservationHoldCommandService;
import kr.kro.airbob.core.domain.reservation.ReservationQuoteService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class ReservationCommandController {

	private final ReservationQuoteService quoteService;
	private final ReservationCheckoutService checkoutService;
	private final ReservationHoldCommandService holdCommandService;
	private final PaymentCancellationCommandService cancellationCommandService;

	@PostMapping("/v1/reservation-quotes")
	@ResponseStatus(HttpStatus.CREATED)
	public ApiResponse<ReservationResponseDto.Quote> createQuote(
		@Valid
		@RequestBody
		ReservationRequestDto.Quote request,
		@CurrentMemberId
		Long memberId) {
		ReservationResponseDto.Quote response = ReservationResponseDto.Quote.from(
			quoteService.createQuote(request.toNewQuote(), memberId));
		return ApiResponse.success(response);
	}

	@PostMapping("/v1/reservations")
	public ApiResponse<ReservationResponseDto.Ready> checkout(
		@Valid
		@RequestBody
		ReservationRequestDto.Checkout request,
		@RequestHeader(name = "Idempotency-Key")
		String idempotencyKey,
		@CurrentMemberId
		Long memberId) {
		ReservationResponseDto.Ready response = ReservationResponseDto.Ready.from(
			checkoutService.checkout(request.toCheckout(), memberId, idempotencyKey));
		return ApiResponse.success(response);
	}

	@DeleteMapping("/v1/reservations/{reservationUid}/hold")
	public ApiResponse<ReservationResponseDto.HoldRelease> releaseHold(
		@PathVariable
		UUID reservationUid,
		@CurrentMemberId
		Long memberId,
		HttpServletResponse response) {
		ReservationResponseDto.HoldRelease holdRelease = ReservationResponseDto.HoldRelease.from(
			holdCommandService.releaseHold(reservationUid, memberId));
		// 서비스가 실패하면 오류 응답에 남지 않도록 결과를 받은 뒤 헤더 설정
		response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
		return ApiResponse.success(holdRelease);
	}

	@PostMapping("/v1/reservations/{reservationUid}/payment-attempts")
	public ApiResponse<ReservationResponseDto.PaymentAttemptReady> beginPaymentAttempt(
		@PathVariable
		UUID reservationUid,
		@CurrentMemberId
		Long memberId,
		HttpServletResponse response) {
		ReservationResponseDto.PaymentAttemptReady paymentAttempt = ReservationResponseDto.PaymentAttemptReady.from(
			holdCommandService.beginPaymentAttempt(reservationUid, memberId));
		// 서비스가 실패하면 오류 응답에 남지 않도록 결과를 받은 뒤 헤더 설정
		response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
		return ApiResponse.success(paymentAttempt);
	}

	@PostMapping("/v1/reservations/{reservationUid}")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public ApiResponse<Void> cancelReservation(
		@PathVariable
		UUID reservationUid,
		@Valid
		@RequestBody
		PaymentRequestDto.Cancel request,
		@CurrentMemberId
		Long memberId,
		HttpServletResponse response) {
		Cancellation cancellation = Cancellation.from(
			cancellationCommandService.requestCancellation(reservationUid, request.toCancellation(), memberId));
		if (cancellation.statusUrl() != null) {
			response.setHeader(HttpHeaders.LOCATION, cancellation.statusUrl());
		}
		return ApiResponse.success();
	}
}
