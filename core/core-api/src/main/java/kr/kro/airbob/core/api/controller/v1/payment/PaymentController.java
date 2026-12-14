package kr.kro.airbob.core.api.controller.v1.payment;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.payment.request.PaymentRequestDto;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponseDto.Accepted;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentResponseDto;
import kr.kro.airbob.core.api.input.PathFormat;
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
	@ResponseStatus(HttpStatus.ACCEPTED)
	public ApiResponse<Accepted> confirmPayment(
		@Valid
		@RequestBody
		PaymentRequestDto.Confirm request,
		@CurrentMemberId
		Long memberId) {
		return ApiResponse.success(Accepted.from(
			paymentOperationCommandService.requestConfirmation(request.toConfirmation(), memberId)));
	}

	@GetMapping("/v1/payments/{paymentKey}")
	public ApiResponse<PaymentResponseDto.PaymentInfo> getPaymentByPaymentKey(
		@PathVariable
		@PathFormat(PathFormat.Kind.PAYMENT_KEY)
		String paymentKey,
		@CurrentMemberId
		Long memberId) {
		PaymentResponseDto.PaymentInfo response = PaymentResponseDto.PaymentInfo.from(
			paymentQueryService.getPaymentByPaymentKey(paymentKey, memberId));
		return ApiResponse.success(response);
	}

	@GetMapping("/v1/payments/orders/{orderId}")
	public ApiResponse<PaymentResponseDto.PaymentInfo> getPaymentByOrderId(
		@PathVariable
		UUID orderId,
		@CurrentMemberId
		Long memberId) {
		PaymentResponseDto.PaymentInfo response = PaymentResponseDto.PaymentInfo.from(
			paymentQueryService.getPaymentByOrderId(orderId, memberId));
		return ApiResponse.success(response);
	}
}
