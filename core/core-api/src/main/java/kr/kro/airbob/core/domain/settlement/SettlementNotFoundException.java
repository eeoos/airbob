package kr.kro.airbob.core.domain.settlement;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class SettlementNotFoundException extends BaseException {

	public SettlementNotFoundException() {
		super(ErrorType.SETTLEMENT_NOT_FOUND);
	}
}
