package kr.kro.airbob.core.domain.settlement;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class SettlementMonthNotClosedException extends BaseException {

	public SettlementMonthNotClosedException() {
		super(ErrorType.SETTLEMENT_MONTH_NOT_CLOSED);
	}
}
