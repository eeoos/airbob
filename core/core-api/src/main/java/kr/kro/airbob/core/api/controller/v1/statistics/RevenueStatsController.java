package kr.kro.airbob.core.api.controller.v1.statistics;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.controller.v1.statistics.response.RevenueStatsResponse;
import kr.kro.airbob.core.domain.statistics.RevenueStatsService;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/stats")
public class RevenueStatsController {

	private final RevenueStatsService revenueStatsService;

	@GetMapping("/revenue")
	public ResponseEntity<ApiResponse<RevenueStatsResponse.DailyRevenues>> getDailyRevenue(
		@RequestParam
		@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
		LocalDate from,
		@RequestParam
		@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
		LocalDate to) {

		validateDateRange(from, to);
		RevenueStatsResponse.DailyRevenues response = RevenueStatsResponse.DailyRevenues.of(from, to,
			revenueStatsService.getDailyRevenue(from, to));
		return ResponseEntity.ok(ApiResponse.success(response));
	}

	@PostMapping("/revenue/recompute")
	public ResponseEntity<ApiResponse<Void>> recompute(
		@RequestParam
		@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
		LocalDate from,
		@RequestParam
		@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
		LocalDate to) {

		validateDateRange(from, to);
		revenueStatsService.backfill(from, to);
		return ResponseEntity.ok(ApiResponse.success());
	}

	private void validateDateRange(LocalDate from, LocalDate to) {
		if (from.isAfter(to) || from.getYear() < 1000 || from.getYear() > 9999
			|| to.getYear() < 1000 || to.getYear() > 9999) {
			throw new CoreException(ErrorType.INVALID_INPUT_VALUE);
		}
	}
}
