package kr.kro.airbob.core.api.controller.v1.reservation;

import java.net.URI;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.payment.request.PaymentRequest;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponse.Cancellation;
import kr.kro.airbob.core.api.controller.v1.reservation.request.ReservationRequest;
import kr.kro.airbob.core.api.controller.v1.reservation.response.ReservationResponse;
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
	public ResponseEntity<ApiResponse<ReservationResponse.Quote>> createQuote(
		@Valid
		@RequestBody
		ReservationRequest.Quote request,
		@CurrentMemberId
		Long memberId) {
		ReservationResponse.Quote response = ReservationResponse.Quote.from(
			quoteService.createQuote(request.toNewQuote(), memberId));
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(response));
	}

	@PostMapping("/v1/reservations")
	public ResponseEntity<ApiResponse<ReservationResponse.Ready>> checkout(
		@Valid
		@RequestBody
		ReservationRequest.Checkout request,
		@RequestHeader(name = "Idempotency-Key")
		String idempotencyKey,
		@CurrentMemberId
		Long memberId) {
		ReservationResponse.Ready response = ReservationResponse.Ready.from(
			checkoutService.checkout(request.toCheckout(), memberId, idempotencyKey));
		return ResponseEntity.ok(ApiResponse.success(response));
	}

	@DeleteMapping("/v1/reservations/{reservationUid}/hold")
	public ResponseEntity<ApiResponse<ReservationResponse.HoldRelease>> releaseHold(
		@PathVariable
		String reservationUid,
		@CurrentMemberId
		Long memberId) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(ApiResponse.success(ReservationResponse.HoldRelease.from(
				holdCommandService.releaseHold(reservationUid, memberId))));
	}

	@PostMapping("/v1/reservations/{reservationUid}/payment-attempts")
	public ResponseEntity<ApiResponse<ReservationResponse.PaymentAttemptReady>> beginPaymentAttempt(
		@PathVariable
		String reservationUid,
		@CurrentMemberId
		Long memberId) {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(ApiResponse.success(ReservationResponse.PaymentAttemptReady.from(
				holdCommandService.beginPaymentAttempt(reservationUid, memberId))));
	}

	@PostMapping("/v1/reservations/{reservationUid}")
	public ResponseEntity<ApiResponse<Void>> cancelReservation(
		@PathVariable
		String reservationUid,
		@Valid
		@RequestBody
		PaymentRequest.Cancel request,
		@CurrentMemberId
		Long memberId) {
		Cancellation response = Cancellation.from(
			cancellationCommandService.requestCancellation(reservationUid, request.toCancellation(), memberId));
		ResponseEntity.BodyBuilder responseBuilder = ResponseEntity.accepted();
		if (response.statusUrl() != null) {
			responseBuilder.location(URI.create(response.statusUrl()));
		}
		return responseBuilder.body(ApiResponse.success());
	}
}
