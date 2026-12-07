package kr.kro.airbob.core.api.controller.v1.statistics.response;

import java.time.LocalDate;
import java.util.List;

import kr.kro.airbob.core.domain.statistics.DailyRevenueTotal;

public class RevenueStatsResponseDto {

	public record DailyRevenue(
		LocalDate date,
		long grossAmount,
		long refundAmount,
		long netAmount,
		long paymentCount,
		long refundCount) {
		public static DailyRevenue from(DailyRevenueTotal total) {
			return new DailyRevenue(total.date(), total.grossAmount(), total.refundAmount(), total.netAmount(),
				total.paymentCount(), total.refundCount());
		}
	}

	public record DailyRevenues(
		LocalDate from,
		LocalDate to,
		String source,
		List<DailyRevenue> items) {
		// 조회 출처. 사전 집계 테이블만 읽으므로 항상 stats다.
		private static final String SOURCE_STATS = "stats";

		public static DailyRevenues of(LocalDate from, LocalDate to, List<DailyRevenueTotal> totals) {
			return new DailyRevenues(from, to, SOURCE_STATS, totals.stream().map(DailyRevenue::from).toList());
		}
	}
}
