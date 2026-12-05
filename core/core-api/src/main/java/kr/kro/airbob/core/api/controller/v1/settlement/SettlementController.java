package kr.kro.airbob.core.api.controller.v1.settlement;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.controller.v1.settlement.response.SettlementResponse;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.settlement.SettlementService;
import kr.kro.airbob.core.domain.settlement.SettlementStatus;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class SettlementController {

	private final SettlementService settlementService;

	private static final String MONTH_PATTERN = "^[1-9][0-9]{3}-(0[1-9]|1[0-2])$";

	// 호스트 본인 정산 목록 (settlement_month = 월초 날짜 범위)
	@GetMapping("/v1/profile/host/settlements")
	public ResponseEntity<ApiResponse<List<SettlementResponse.HostSettlement>>> getHostSettlements(
		@RequestParam
		@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
		LocalDate from,
		@RequestParam
		@DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
		LocalDate to,
		@CurrentMemberId
		Long hostId) {

		validateDateRange(from, to);
		return ResponseEntity.ok(ApiResponse.success(settlementService.getHostSettlements(hostId, from, to).stream()
			.map(SettlementResponse.HostSettlement::from)
			.toList()));
	}

	// 호스트 대시보드 요약(정산 예정/누적 지급 총액·건수)
	@GetMapping("/v1/profile/host/settlements/summary")
	public ResponseEntity<ApiResponse<SettlementResponse.HostSummary>> getHostSummary(
		@CurrentMemberId
		Long hostId) {
		return ResponseEntity.ok(ApiResponse.success(
			SettlementResponse.HostSummary.from(settlementService.getHostSummary(hostId))));
	}

	// 호스트 본인 정산 상세(숙소별 내역)
	@GetMapping("/v1/profile/host/settlements/{settlementId}")
	public ResponseEntity<ApiResponse<SettlementResponse.SettlementDetail>> getHostSettlementDetail(
		@PathVariable
		Long settlementId,
		@CurrentMemberId
		Long hostId) {

		return ResponseEntity.ok(ApiResponse.success(
			SettlementResponse.SettlementDetail.from(settlementService.getSettlementDetail(settlementId, hostId))));
	}

	// 관리자: 월별 정산 조회 (status optional 필터)
	@GetMapping("/v1/admin/settlements")
	public ResponseEntity<ApiResponse<List<SettlementResponse.AdminSettlement>>> getSettlements(
		@RequestParam
		String month,
		@RequestParam(required = false)
		SettlementStatus status) {

		return ResponseEntity.ok(ApiResponse.success(
			settlementService.getSettlements(parseMonth(month), status).stream()
				.map(SettlementResponse.AdminSettlement::from)
				.toList()));
	}

	// 관리자: 단월 정산 생성/재집계 (month = YYYY-MM)
	@PostMapping("/v1/admin/settlements/generate")
	public ResponseEntity<ApiResponse<Void>> generate(
		@RequestParam
		String month) {
		settlementService.generateMonth(parseMonth(month));
		return ResponseEntity.ok(ApiResponse.success());
	}

	// 관리자: 월 구간 백필 (from, to = YYYY-MM)
	@PostMapping("/v1/admin/settlements/backfill")
	public ResponseEntity<ApiResponse<Void>> backfill(
		@RequestParam
		String from,
		@RequestParam
		String to) {
		YearMonth first = parseMonth(from);
		YearMonth last = parseMonth(to);
		if (first.isAfter(last)) {
			throw new CoreException(ErrorType.INVALID_INPUT_VALUE);
		}
		settlementService.backfill(first, last);
		return ResponseEntity.ok(ApiResponse.success());
	}

	// 관리자: 지급 처리(PENDING → PAID)
	@PostMapping("/v1/admin/settlements/{settlementId}/pay")
	public ResponseEntity<ApiResponse<Void>> pay(
		@PathVariable
		Long settlementId) {
		settlementService.markPaid(settlementId);
		return ResponseEntity.ok(ApiResponse.success());
	}

	private YearMonth parseMonth(String value) {
		if (!value.matches(MONTH_PATTERN)) {
			throw new CoreException(ErrorType.INVALID_INPUT_VALUE);
		}
		return YearMonth.parse(value);
	}

	private void validateDateRange(LocalDate from, LocalDate to) {
		if (from.isAfter(to) || from.getYear() < 1000 || from.getYear() > 9999
			|| to.getYear() < 1000 || to.getYear() > 9999) {
			throw new CoreException(ErrorType.INVALID_INPUT_VALUE);
		}
	}
}
