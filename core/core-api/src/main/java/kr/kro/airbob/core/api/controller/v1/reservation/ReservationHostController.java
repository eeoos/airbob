package kr.kro.airbob.core.api.controller.v1.reservation;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.controller.v1.reservation.response.ReservationResponseDto;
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
	public ApiResponse<ReservationResponseDto.HostReservationInfos> getHostReservations(
		@CursorParam
		CursorRequest.CursorPageRequest cursorRequest,
		@RequestParam(required = false)
		ReservationFilterType filterType,
		@CurrentMemberId
		Long hostId) {

		ReservationResponseDto.HostReservationInfos response = ReservationResponseDto.HostReservationInfos.from(
			queryService.getHostReservations(hostId, cursorRequest, filterType));

		return ApiResponse.success(response);
	}

	@GetMapping("/v1/profile/host/reservations/{reservationUid}")
	public ApiResponse<ReservationResponseDto.HostDetail> getHostReservationDetail(
		@PathVariable
		UUID reservationUid,
		@CurrentMemberId
		Long hostId) {

		ReservationResponseDto.HostDetail response = ReservationResponseDto.HostDetail.from(
			queryService.getHostReservationDetail(reservationUid, hostId));

		return ApiResponse.success(response);
	}
}
