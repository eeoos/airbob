package kr.kro.airbob.core.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.then;

import java.time.Clock;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.core.domain.reservation.port.ReservationReviewReader;
import kr.kro.airbob.core.domain.reservation.repository.ReservationRepository;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("예약 조회 서비스의 상세 조회")
class ReservationQueryServiceTest {

	private static final long MEMBER_ID = 10L;
	private static final String RESERVATION_UID = "00000000-0000-0000-0000-000000000020";

	@Mock
	private ReservationRepository reservationRepository;
	@Mock
	private ReservationReviewReader reviewReader;
	@Mock
	private CursorPageInfoCreator cursorPageInfoCreator;
	@Mock
	private Clock clock;

	private ReservationQueryService service;

	@BeforeEach
	void setUp() {
		service = new ReservationQueryService(new ReservationReader(reservationRepository), reviewReader,
			cursorPageInfoCreator, clock);
	}

	@Test
	@DisplayName("해석할 수 없는 게스트 예약 UID는 예약과 리뷰를 조회하지 않고 없는 예약으로 거절한다")
	void rejectsMalformedGuestUidBeforeQuerying() {
		assertThatThrownBy(() -> service.getMyReservationDetail("not-a-uuid", MEMBER_ID))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));

		then(reservationRepository).shouldHaveNoInteractions();
		then(reviewReader).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("해석할 수 없는 호스트 예약 UID는 예약과 리뷰를 조회하지 않고 없는 예약으로 거절한다")
	void rejectsMalformedHostUidBeforeQuerying() {
		assertThatThrownBy(() -> service.getHostReservationDetail("not-a-uuid", MEMBER_ID))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));

		then(reservationRepository).shouldHaveNoInteractions();
		then(reviewReader).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("없거나 다른 회원의 게스트 예약은 리뷰를 확인하지 않고 없는 예약으로 거절한다")
	void rejectsMissingGuestReservationWithoutReviewLookup() {
		assertThatThrownBy(() -> service.getMyReservationDetail(RESERVATION_UID, MEMBER_ID))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));

		then(reservationRepository).should()
			.findReservationDetailByUidAndGuestId(UUID.fromString(RESERVATION_UID), MEMBER_ID);
		then(reviewReader).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("없거나 현재 소유자가 아닌 호스트의 예약은 리뷰를 확인하지 않고 없는 예약으로 거절한다")
	void rejectsMissingHostReservation() {
		assertThatThrownBy(() -> service.getHostReservationDetail(RESERVATION_UID, MEMBER_ID))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));

		then(reservationRepository).should()
			.findHostReservationDetailByUidAndHostId(UUID.fromString(RESERVATION_UID), MEMBER_ID);
		then(reviewReader).shouldHaveNoInteractions();
	}
}
