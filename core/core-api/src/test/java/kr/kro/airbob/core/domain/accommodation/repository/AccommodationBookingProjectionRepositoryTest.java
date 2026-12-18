package kr.kro.airbob.core.domain.accommodation.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationBookingProjection;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.Address;
import kr.kro.airbob.core.domain.accommodation.OccupancyPolicy;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;

@ContainerDataJpaTest
@ActiveProfiles("test")
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class})
@DisplayName("숙소 예약용 경량 조회 테스트")
class AccommodationBookingProjectionRepositoryTest {

	@Autowired
	private AccommodationRepository accommodationRepository;

	@Autowired
	private MemberRepository memberRepository;

	@Test
	@DisplayName("게시 숙소의 시간대와 체크인 시간만 예약용 projection으로 조회한다")
	void findsPublishedAccommodationTimeZoneAndCheckInTimeOnly() {
		Member host = memberRepository.save(Member.builder()
			.email("booking-projection@test.com")
			.nickname("booking-projection")
			.password("synthetic-password-hash").build());
		Accommodation published = saveAccommodation(host, AccommodationStatus.PUBLISHED, "America/New_York");
		Accommodation draft = saveAccommodation(host, AccommodationStatus.DRAFT, "Asia/Seoul");

		assertThat(accommodationRepository.findBookingProjectionByIdAndStatus(
			published.getId(), AccommodationStatus.PUBLISHED))
			.hasValue(new AccommodationBookingProjection("America/New_York", LocalTime.of(16, 30)));
		assertThat(accommodationRepository.findBookingProjectionByIdAndStatus(
			draft.getId(), AccommodationStatus.PUBLISHED))
			.isEmpty();
	}

	private Accommodation saveAccommodation(
		Member host,
		AccommodationStatus status,
		String timeZoneId) {
		return accommodationRepository.save(Accommodation.builder()
			.member(host)
			.name("booking-projection-" + status)
			.checkInTime(LocalTime.of(16, 30))
			.checkOutTime(LocalTime.of(11, 0))
			.currency("KRW")
			.description("설명")
			.type("HOUSE")
			.basePrice(100_000L)
			.address(Address.builder().country("대한민국").city("서울").street("양화로").postalCode("04000")
				.latitude(37.5).longitude(126.9).build())
			.occupancyPolicy(OccupancyPolicy.builder().maxOccupancy(2).infantOccupancy(0).petOccupancy(0).build())
			.timeZoneId(timeZoneId)
			.status(status)
			.build());
	}
}
