package kr.kro.airbob.core.domain.settlement;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class SettlementAlreadyPaidException extends BaseException {

	public SettlementAlreadyPaidException() {
		super(ErrorType.SETTLEMENT_ALREADY_PAID);
	}
}
