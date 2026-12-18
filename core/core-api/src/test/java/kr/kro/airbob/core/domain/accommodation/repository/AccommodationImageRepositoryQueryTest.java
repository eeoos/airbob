package kr.kro.airbob.core.domain.accommodation.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationImage;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.Address;
import kr.kro.airbob.core.domain.accommodation.OccupancyPolicy;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;

@ContainerDataJpaTest
@ActiveProfiles("test")
@Import({
	ClockConfiguration.class,
	JpaAuditingConfiguration.class,
	QueryDslConfiguration.class,
	AccommodationImageRepositoryQueryTest.SqlCaptureConfiguration.class
})
@DisplayName("숙소 이미지 저장소 쿼리 테스트")
class AccommodationImageRepositoryQueryTest {

	@Autowired
	private AccommodationImageRepository accommodationImageRepository;

	@Autowired
	private AccommodationRepository accommodationRepository;

	@Autowired
	private MemberRepository memberRepository;

	@Autowired
	private CapturingStatementInspector sqlInspector;

	@Test
	@DisplayName("숙소 ID로 이미지를 ID 오름차순 조회하고 숙소 조인 없이 빈 결과도 반환한다")
	void findsImagesByAccommodationIdWithoutAccommodationJoin() {
		Member member = memberRepository.save(Member.builder()
			.email("accommodation-image-query@test.com")
			.nickname("image-query")
			.password("synthetic-password-hash").build());
		Accommodation target = saveAccommodation(member, "target");
		Accommodation withoutImages = saveAccommodation(member, "without-images");
		AccommodationImage first = accommodationImageRepository.save(AccommodationImage.builder()
			.accommodation(target)
			.imageUrl("https://example.com/first.jpg")
			.build());
		AccommodationImage second = accommodationImageRepository.save(AccommodationImage.builder()
			.accommodation(target)
			.imageUrl("https://example.com/second.jpg")
			.build());
		accommodationImageRepository.flush();

		sqlInspector.clear();
		List<AccommodationImage> images = accommodationImageRepository
			.findByAccommodationIdOrderByIdAsc(target.getId());

		assertThat(images)
			.extracting(AccommodationImage::getId)
			.containsExactly(first.getId(), second.getId());
		assertThat(sqlInspector.singleSelect())
			.contains(".accommodation_id=?")
			.contains(" order by ")
			.doesNotContain(" join accommodation ");

		assertThat(accommodationImageRepository.findByAccommodationIdOrderByIdAsc(withoutImages.getId()))
			.isEmpty();
	}

	private Accommodation saveAccommodation(Member member, String name) {
		return accommodationRepository.save(Accommodation.builder().currency("KRW")
			.member(member)
			.name(name)
			.checkInTime(LocalTime.of(15, 0))
			.checkOutTime(LocalTime.of(11, 0))
			.status(AccommodationStatus.PUBLISHED)
			.description("설명")
			.type("HOUSE")
			.basePrice(100_000L)
			.timeZoneId("Asia/Seoul")
			.address(Address.builder().country("대한민국").city("서울").street("양화로").postalCode("04000").latitude(37.5665)
				.longitude(126.978).build())
			.occupancyPolicy(OccupancyPolicy.builder().maxOccupancy(4).infantOccupancy(0).petOccupancy(0).build())
			.build());
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class SqlCaptureConfiguration {

		@Bean
		CapturingStatementInspector capturingStatementInspector() {
			return new CapturingStatementInspector();
		}

		@Bean
		HibernatePropertiesCustomizer testStatementInspectorCustomizer(
			CapturingStatementInspector inspector) {
			return (Map<String, Object> properties) -> properties.put(
				"hibernate.session_factory.statement_inspector", inspector);
		}
	}

	static class CapturingStatementInspector implements StatementInspector {

		private final List<String> statements = new ArrayList<>();

		@Override
		public String inspect(String sql) {
			statements.add(normalize(sql));
			return sql;
		}

		void clear() {
			statements.clear();
		}

		String singleSelect() {
			List<String> selects = statements.stream()
				.filter(sql -> sql.startsWith("select "))
				.toList();
			assertThat(selects).hasSize(1);
			return selects.getFirst();
		}

		private String normalize(String sql) {
			return sql.replaceAll("\\s+", " ")
				.toLowerCase(Locale.ROOT)
				.trim();
		}
	}
}
