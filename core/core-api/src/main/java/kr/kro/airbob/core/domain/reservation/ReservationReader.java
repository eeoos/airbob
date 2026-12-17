package kr.kro.airbob.core.domain.reservation;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.accommodation.port.AccommodationReservationReader;
import kr.kro.airbob.core.domain.reservation.repository.ReservationRepository;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * 예약 조회 구현 컴포넌트
 * 다른 도메인은 ReservationRepository 대신 이 컴포넌트로 읽음
 */
@Component
@RequiredArgsConstructor
public class ReservationReader implements AccommodationReservationReader {

	private final ReservationRepository reservationRepository;

	/**
	 * 예약 행의 FOR UPDATE 잠금
	 * 예약 → 날짜 행 잠금 순서의 첫 단계
	 */
	public Reservation readForUpdate(Long reservationId) {
		return reservationRepository.findByIdWithLock(reservationId)
			.orElseThrow(() -> new CoreException(ErrorType.RESERVATION_NOT_FOUND));
	}

	/** 예약 UID로 찾은 예약 행의 FOR UPDATE 잠금 */
	public Reservation readByUidForUpdate(UUID reservationUid) {
		return reservationRepository.findByReservationUidWithLock(reservationUid)
			.orElseThrow(() -> new CoreException(ErrorType.RESERVATION_NOT_FOUND));
	}

	/**
	 * 이미 끝난 멱등 체크아웃 요청이 만든 예약의 재조회
	 * 게스트가 다르면 상태가 바뀐 것으로 봄
	 */
	public Reservation readCheckoutReplay(Long reservationId, Long guestId) {
		return reservationRepository.findCheckoutReplayByIdAndGuestId(reservationId, guestId)
			.orElseThrow(() -> new CoreException(ErrorType.RESERVATION_STATE_CHANGE_FAILED));
	}

	/**
	 * 예약 UID로 찾은 게스트 본인 예약의 FOR UPDATE 잠금
	 * 없거나 다른 게스트의 예약이면 없는 것으로 봄
	 */
	public Reservation readGuestOwnedForUpdate(UUID reservationUid, Long guestId) {
		return reservationRepository.findByReservationUidAndGuestIdWithLock(reservationUid, guestId)
			.orElseThrow(() -> new CoreException(ErrorType.RESERVATION_NOT_FOUND));
	}

	/** 만료 시각이 cutoff 이전인 결제 대기 예약을 정리용으로 잠가 최대 batchSize건 읽음 */
	public List<Reservation> readExpiredPendingBatchForCleanup(Instant cutoff, int batchSize) {
		return reservationRepository.findExpiredPendingBatchForCleanup(cutoff, batchSize);
	}

	/**
	 * 색인 기간 안에서 숙소의 활성 예약 날짜 구간
	 * 잠그지 않는 조회
	 */
	public List<ReservationDateRange> readActiveRanges(
		Long accommodationId, LocalDate windowStartInclusive, LocalDate windowEndExclusive) {
		return reservationRepository.findActiveReservationRangesByAccommodationId(
			accommodationId, windowStartInclusive, windowEndExclusive);
	}

	/**
	 * 회원이 이 숙소에 묵고 체크아웃까지 마친 예약이 있는지 여부
	 * 잠그지 않는 조회
	 */
	public boolean existsPastCompletedReservationByGuest(Long accommodationId, Long memberId, Instant now) {
		return reservationRepository.existsPastCompletedReservationByGuest(accommodationId, memberId, now);
	}

	@Override
	public boolean existsFutureInventoryReservationForShare(Long accommodationId, Instant now) {
		return reservationRepository.existsFutureInventoryReservationForShare(accommodationId, now);
	}

	/**
	 * 게스트 예약 목록
	 * now는 결제 대기 만료와 필터(예정·지난 예약)의 판단 기준
	 */
	public Slice<GuestReservationListProjection> readGuestPage(
		Long guestId, CursorRequest.CursorPageRequest cursor, ReservationFilterType filterType, Instant now) {
		return reservationRepository.findMyReservationsByGuestIdWithCursor(
			guestId, cursor.lastId(), cursor.lastCreatedAt(), filterType, now, PageRequest.of(0, cursor.size()));
	}

	public GuestReservationDetailProjection readGuestDetail(UUID reservationUid, Long guestId) {
		return reservationRepository.findReservationDetailByUidAndGuestId(reservationUid, guestId)
			.orElseThrow(() -> new CoreException(ErrorType.RESERVATION_NOT_FOUND));
	}

	public Slice<HostReservationListProjection> readHostPage(
		Long hostId, CursorRequest.CursorPageRequest cursor, ReservationFilterType filterType, Instant now) {
		return reservationRepository.findHostReservationsByHostIdWithCursor(
			hostId, cursor.lastId(), cursor.lastCreatedAt(), filterType, now, PageRequest.of(0, cursor.size()));
	}

	public HostReservationDetailProjection readHostDetail(UUID reservationUid, Long hostId) {
		return reservationRepository.findHostReservationDetailByUidAndHostId(reservationUid, hostId)
			.orElseThrow(() -> new CoreException(ErrorType.RESERVATION_NOT_FOUND));
	}
}
