package kr.kro.airbob.core.domain.settlement;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class SettlementAccessDeniedException extends BaseException {

	public SettlementAccessDeniedException() {
		super(ErrorType.SETTLEMENT_ACCESS_DENIED);
	}
}
