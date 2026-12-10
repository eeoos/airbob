package kr.kro.airbob.core.domain.accommodation.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;

@ContainerDataJpaTest
@ActiveProfiles("test")
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("숙소 예약용 경량 조회 테스트")
class AccommodationBookingProjectionRepositoryTest {

	@Autowired
	private AccommodationRepository accommodationRepository;

	@Autowired
	private MemberRepository memberRepository;

	@Test
	@DisplayName("게시 숙소의 시간대만 예약용 projection으로 조회한다")
	void findsPublishedAccommodationTimeZoneOnly() {
		Member host = memberRepository.save(Member.builder()
			.email("booking-projection@test.com")
			.nickname("booking-projection")
			.build());
		Accommodation published = saveAccommodation(host, AccommodationStatus.PUBLISHED, "America/New_York");
		Accommodation draft = saveAccommodation(host, AccommodationStatus.DRAFT, "Asia/Seoul");

		assertThat(accommodationRepository.findBookingProjectionByIdAndStatus(
			published.getId(), AccommodationStatus.PUBLISHED))
			.hasValueSatisfying(projection -> assertThat(projection.timeZoneId()).isEqualTo("America/New_York"));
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
			.checkInTime(LocalTime.of(15, 0))
			.checkOutTime(LocalTime.of(11, 0))
			.timeZoneId(timeZoneId)
			.status(status)
			.build());
	}
}
