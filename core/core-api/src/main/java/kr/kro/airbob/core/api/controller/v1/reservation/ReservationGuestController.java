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
public class ReservationGuestController {

	private final ReservationQueryService queryService;

	@GetMapping("/v1/profile/guest/reservations/{reservationUid}")
	public ResponseEntity<ApiResponse<ReservationResponse.GuestDetail>> getGuestReservationDetail(
		@PathVariable
		String reservationUid,
		@CurrentMemberId
		Long memberId) {
		ReservationResponse.GuestDetail response = ReservationResponse.GuestDetail.from(
			queryService.getMyReservationDetail(reservationUid, memberId));
		return ResponseEntity.ok(ApiResponse.success(response));
	}

	@GetMapping("/v1/profile/guest/reservations")
	public ResponseEntity<ApiResponse<ReservationResponse.GuestReservationInfos>> getGuestReservations(
		@CursorParam
		CursorRequest.CursorPageRequest request,
		@RequestParam(required = false)
		ReservationFilterType filterType,
		@CurrentMemberId
		Long memberId) {
		ReservationResponse.GuestReservationInfos response = ReservationResponse.GuestReservationInfos.from(
			queryService.getMyReservations(memberId, request, filterType));
		return ResponseEntity.ok(ApiResponse.success(response));
	}
}
