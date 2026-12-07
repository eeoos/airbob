package kr.kro.airbob.core.api.controller.v1.payment;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletResponse;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponseDto.Detail;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.payment.PaymentOperationQueryService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class PaymentOperationController {

	private final PaymentOperationQueryService paymentOperationQueryService;

	@GetMapping("/api/v1/payment-operations/{operationId}")
	public ApiResponse<Detail> get(
		@PathVariable
		UUID operationId,
		@CurrentMemberId
		Long memberId,
		HttpServletResponse response) {
		Detail detail = Detail.from(paymentOperationQueryService.get(operationId, memberId));
		// 서비스가 실패하면 오류 응답에 남지 않도록 결과를 받은 뒤 헤더 설정
		response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
		return ApiResponse.success(detail);
	}
}
