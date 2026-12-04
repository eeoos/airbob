package kr.kro.airbob.core.api.controller.v1.payment;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.payment.request.PaymentRequest;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponse.Accepted;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentResponse;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.payment.PaymentOperationCommandService;
import kr.kro.airbob.core.domain.payment.PaymentQueryService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class PaymentController {

	private final PaymentOperationCommandService paymentOperationCommandService;
	private final PaymentQueryService paymentQueryService;

	@PostMapping("/v1/payments/confirm")
	public ResponseEntity<ApiResponse<Accepted>> confirmPayment(
		@Valid
		@RequestBody
		PaymentRequest.Confirm request,
		@CurrentMemberId
		Long memberId) {
		return ResponseEntity.accepted()
			.body(ApiResponse.success(Accepted.from(
				paymentOperationCommandService.requestConfirmation(request.toConfirmation(), memberId))));
	}

	@GetMapping("/v1/payments/{paymentKey}")
	public ResponseEntity<ApiResponse<PaymentResponse.PaymentInfo>> getPaymentByPaymentKey(
		@PathVariable
		String paymentKey,
		@CurrentMemberId
		Long memberId) {
		PaymentResponse.PaymentInfo response = PaymentResponse.PaymentInfo.from(
			paymentQueryService.getPaymentByPaymentKey(paymentKey, memberId));
		return ResponseEntity.ok(ApiResponse.success(response));
	}

	@GetMapping("/v1/payments/orders/{orderId}")
	public ResponseEntity<ApiResponse<PaymentResponse.PaymentInfo>> getPaymentByOrderId(
		@PathVariable
		String orderId,
		@CurrentMemberId
		Long memberId) {
		PaymentResponse.PaymentInfo response = PaymentResponse.PaymentInfo.from(
			paymentQueryService.getPaymentByOrderId(orderId, memberId));
		return ResponseEntity.ok(ApiResponse.success(response));
	}
}
