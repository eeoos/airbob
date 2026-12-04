package kr.kro.airbob.core.api.controller.v1.reservation;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.controller.v1.reservation.response.ReservationResponse;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.reservation.ReservationFilterType;
import kr.kro.airbob.core.domain.reservation.ReservationQueryService;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class ReservationHostController {

	private final ReservationQueryService queryService;

	@GetMapping("/v1/profile/host/reservations")
	public ResponseEntity<ApiResponse<ReservationResponse.HostReservationInfos>> getHostReservations(
		@CursorParam
		CursorRequest.CursorPageRequest cursorRequest,
		@RequestParam(required = false)
		ReservationFilterType filterType,
		@CurrentMemberId
		Long hostId) {

		ReservationResponse.HostReservationInfos response = ReservationResponse.HostReservationInfos.from(
			queryService.getHostReservations(hostId, cursorRequest, filterType));

		return ResponseEntity.ok(ApiResponse.success(response));
	}

	@GetMapping("/v1/profile/host/reservations/{reservationUid}")
	public ResponseEntity<ApiResponse<ReservationResponse.HostDetail>> getHostReservationDetail(
		@PathVariable
		String reservationUid,
		@CurrentMemberId
		Long hostId) {

		ReservationResponse.HostDetail response = ReservationResponse.HostDetail.from(
			queryService.getHostReservationDetail(reservationUid, hostId));

		return ResponseEntity.ok(ApiResponse.success(response));
	}
}
