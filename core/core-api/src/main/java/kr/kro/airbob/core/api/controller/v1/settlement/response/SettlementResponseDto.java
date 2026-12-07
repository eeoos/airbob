package kr.kro.airbob.core.api.controller.v1.settlement.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import kr.kro.airbob.core.domain.settlement.HostSettlementDetail;
import kr.kro.airbob.core.domain.settlement.HostSettlementTotals;
import kr.kro.airbob.core.domain.settlement.SettlementLine;
import kr.kro.airbob.core.domain.settlement.SettlementStatus;
import kr.kro.airbob.core.domain.settlement.SettlementSummary;

public class SettlementResponseDto {

	public record HostSettlement(
		Long settlementId,
		LocalDate settlementMonth,
		long grossAmount,
		long refundAmount,
		long netAmount,
		BigDecimal commissionRate,
		long commissionAmount,
		long payoutAmount,
		SettlementStatus status,
		Instant settledAt) {
		public static HostSettlement from(SettlementSummary s) {
			return new HostSettlement(
				s.settlementId(),
				s.settlementMonth(),
				s.grossAmount(),
				s.refundAmount(),
				s.netAmount(),
				s.commissionRate(),
				s.commissionAmount(),
				s.payoutAmount(),
				s.status(),
				s.settledAt());
		}
	}

	// 정산 상세: 요약 + 숙소별 내역(commission/payout은 호스트 단위 요약에만, 라인은 매출 기여)
	public record SettlementDetail(
		Long settlementId,
		Long hostId,
		LocalDate settlementMonth,
		long grossAmount,
		long refundAmount,
		long netAmount,
		BigDecimal commissionRate,
		long commissionAmount,
		long payoutAmount,
		SettlementStatus status,
		Instant settledAt,
		List<LineItem> items) {
		public static SettlementDetail from(HostSettlementDetail detail) {
			SettlementSummary s = detail.settlement();
			List<LineItem> items = detail.lines().stream().map(LineItem::from).toList();
			return new SettlementDetail(
				s.settlementId(), s.hostId(), s.settlementMonth(),
				s.grossAmount(), s.refundAmount(), s.netAmount(),
				s.commissionRate(), s.commissionAmount(), s.payoutAmount(),
				s.status(), s.settledAt(), items);
		}
	}

	public record LineItem(
		Long accommodationId,
		String accommodationName,
		long grossAmount,
		long refundAmount,
		long netAmount) {
		public static LineItem from(SettlementLine line) {
			return new LineItem(
				line.accommodationId(),
				line.accommodationName(),
				nz(line.grossAmount()),
				nz(line.refundAmount()),
				nz(line.netAmount()));
		}

		private static long nz(Long v) {
			return v == null ? 0L : v;
		}
	}

	// 호스트 대시보드 요약: 정산 예정/누적 지급 총액과 건수
	public record HostSummary(
		long pendingPayoutTotal,
		long pendingCount,
		long paidPayoutTotal,
		long paidCount) {
		public static HostSummary from(HostSettlementTotals totals) {
			return new HostSummary(
				totals.pendingPayoutTotal(),
				totals.pendingCount(),
				totals.paidPayoutTotal(),
				totals.paidCount());
		}
	}

	// 관리자 조회용(호스트 식별 포함)
	public record AdminSettlement(
		Long settlementId,
		Long hostId,
		LocalDate settlementMonth,
		long grossAmount,
		long refundAmount,
		long netAmount,
		BigDecimal commissionRate,
		long commissionAmount,
		long payoutAmount,
		SettlementStatus status,
		Instant settledAt) {
		public static AdminSettlement from(SettlementSummary s) {
			return new AdminSettlement(
				s.settlementId(),
				s.hostId(),
				s.settlementMonth(),
				s.grossAmount(),
				s.refundAmount(),
				s.netAmount(),
				s.commissionRate(),
				s.commissionAmount(),
				s.payoutAmount(),
				s.status(),
				s.settledAt());
		}
	}
}
