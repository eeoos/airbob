package kr.kro.airbob.core.domain.payment;

import java.time.Clock;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PaymentOperationQueryService {

	private final PaymentOperationReader operationReader;
	private final Clock clock;

	@Transactional(readOnly = true)
	public PaymentOperationDetail get(UUID operationUid, Long memberId) {
		PaymentOperationDetailRow operation = operationReader.readDetail(operationUid);
		if (!Objects.equals(operation.requesterMemberId(), memberId)) {
			throw new CoreException(ErrorType.PAYMENT_OPERATION_NOT_FOUND);
		}
		return PaymentOperationDetail.of(operation, clock.instant());
	}
}
