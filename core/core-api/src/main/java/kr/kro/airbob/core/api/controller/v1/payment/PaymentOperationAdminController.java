package kr.kro.airbob.core.api.controller.v1.payment;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.payment.request.PaymentOperationAdminRequestDto.MarkNotPaid;
import kr.kro.airbob.core.api.controller.v1.payment.request.PaymentOperationAdminRequestDto.Reconciliation;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationAdminResponseDto.ActionAccepted;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationAdminResponseDto.ManualReviewQueue;
import kr.kro.airbob.core.api.input.QueryRange;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewCommandService;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewQueryService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/payment-operations")
public class PaymentOperationAdminController {

	private final PaymentOperationManualReviewQueryService queryService;
	private final PaymentOperationManualReviewCommandService commandService;

	@GetMapping("/manual-review")
	public ApiResponse<ManualReviewQueue> getManualReviewQueue(
		@RequestParam(defaultValue = "50")
		@QueryRange(min = 1, max = PaymentOperationManualReviewQueryService.MAX_LIMIT)
		int limit) {
		return ApiResponse.success(ManualReviewQueue.from(queryService.getManualReviewQueue(limit)));
	}

	@PostMapping("/{operationId}/reconciliation")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public ApiResponse<ActionAccepted> requestReconciliation(
		@PathVariable
		UUID operationId,
		@CurrentMemberId
		Long actorMemberId,
		@RequestBody
		@Valid
		Reconciliation request) {
		ActionAccepted response = ActionAccepted.from(
			commandService.requestReconciliation(operationId, actorMemberId, request.expectedVersion()));
		return ApiResponse.success(response);
	}

	@PostMapping("/{operationId}/mark-not-paid")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public ApiResponse<ActionAccepted> markNotPaid(
		@PathVariable
		UUID operationId,
		@CurrentMemberId
		Long actorMemberId,
		@RequestBody
		@Valid
		MarkNotPaid request) {
		ActionAccepted response = ActionAccepted.from(commandService.markNotPaid(
			operationId,
			actorMemberId,
			request.expectedVersion(),
			request.reasonCode(),
			request.evidenceReference()));
		return ApiResponse.success(response);
	}
}
