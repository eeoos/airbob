package kr.kro.airbob.core.api.controller.v1.accommodation.response;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.core.io.ClassPathResource;

import kr.kro.airbob.core.api.controller.v1.image.response.ImageResponseDto;
import kr.kro.airbob.core.api.controller.v1.recentlyviewed.response.RecentlyViewedResponseDto;
import kr.kro.airbob.core.domain.accommodation.AccommodationDetailSnapshot;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.HostAccommodationDetailProjection;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Tag("context")
@JsonTest
@DisplayName("숙소 상세 응답 JSON 테스트")
class AccommodationResponseDtoJsonTest {

	@Autowired
	private ObjectMapper objectMapper;

	@Test
	@DisplayName("호스트 편집 응답은 후기 요약·호스트·좌표 없이 편집 계약을 반환한다")
	void serializesHostEditorContractWithoutPublicDetailFields() throws Exception {
		HostAccommodationDetailProjection accommodation = new HostAccommodationDetailProjection(
			31L, "합정 테스트 숙소", "조용한 숙소", "APARTMENT", 125_000L, "KRW",
			LocalTime.of(15, 0), LocalTime.of(11, 0), "Asia/Seoul", AccommodationStatus.DRAFT,
			"대한민국", "서울특별시", "서울", "마포구", "월드컵북로", "101호", "04000", 4, 1, 0);
		AccommodationResponseDto.HostDetail response = AccommodationResponseDto.HostDetail.from(accommodation,
			List.of(new AmenityResponseDto.AmenityInfo("WIFI", 1)),
			List.of(new ImageResponseDto.ImageInfo(301L, "/room-301.png")));

		JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(response));
		try (var fixture = new ClassPathResource("contracts/host-accommodation-editor.json").getInputStream()) {
			assertThat(json).isEqualTo(objectMapper.readTree(fixture));
		}
		assertThat(json.has("host")).isFalse();
		assertThat(json.has("coordinate")).isFalse();
		assertThat(json.has("review_summary")).isFalse();
	}

	@Test
	@DisplayName("예약 가능 기간과 예약 불가 구간을 snake case로 반환한다")
	void serializesBookingWindowAndUnavailableRanges() {
		AccommodationResponseDto.Availability response = AccommodationResponseDto.Availability.builder()
			.bookingWindowStartInclusive(LocalDate.of(2026, 8, 1))
			.bookingWindowEndExclusive(LocalDate.of(2026, 11, 1))
			.unavailableRanges(List.of(
				new AccommodationResponseDto.UnavailableDateRange(
					LocalDate.of(2026, 8, 1),
					LocalDate.of(2026, 8, 4))))
			.build();

		JsonNode json = objectMapper.valueToTree(response);

		assertThat(json.path("booking_window_start_inclusive").asString())
			.isEqualTo("2026-08-01");
		assertThat(json.path("booking_window_end_exclusive").asString())
			.isEqualTo("2026-11-01");
		assertThat(json.path("unavailable_ranges").path(0).path("start_date").asString())
			.isEqualTo("2026-08-01");
		assertThat(json.path("unavailable_ranges").path(0).path("end_date_exclusive").asString())
			.isEqualTo("2026-08-04");
		assertThat(json.has("unavailable_dates")).isFalse();
	}

	@Test
	@DisplayName("숙소 상세 응답에는 예약 가능 정보가 포함되지 않는다")
	void accommodationDetailExcludesAvailability() {
		AccommodationResponseDto.DetailInfo response = AccommodationResponseDto.DetailInfo.builder()
			.build();

		JsonNode json = objectMapper.valueToTree(response);

		assertThat(json.has("booking_window_start_inclusive")).isFalse();
		assertThat(json.has("booking_window_end_exclusive")).isFalse();
		assertThat(json.has("unavailable_ranges")).isFalse();
	}

	@Test
	@DisplayName("숙소 현지 시간대 식별자를 snake case로 반환한다")
	void serializesAccommodationTimeZoneIdInSnakeCase() {
		AccommodationDetailSnapshot snapshot = new AccommodationDetailSnapshot(
			1L, "숙소", null, null, null, null, null, null,
			"America/New_York", null, null, null, null, List.of(), List.of(), null);
		AccommodationResponseDto.DetailInfo response = AccommodationResponseDto.DetailInfo.from(
			snapshot, false);

		JsonNode json = objectMapper.valueToTree(response);

		assertThat(json.path("time_zone_id").asString()).isEqualTo("America/New_York");
		assertThat(json.has("timeZoneId")).isFalse();
	}

	@Test
	@DisplayName("호스트 상세에도 숙소 현지 시간대 식별자를 반환한다")
	void serializesHostAccommodationTimeZoneId() {
		HostAccommodationDetailProjection accommodation = mock(HostAccommodationDetailProjection.class);
		given(accommodation.timeZoneId()).willReturn("Europe/Paris");
		AccommodationResponseDto.HostDetail response = AccommodationResponseDto.HostDetail.from(
			accommodation,
			List.of(),
			List.of());

		JsonNode json = objectMapper.valueToTree(response);

		assertThat(json.path("time_zone_id").asString()).isEqualTo("Europe/Paris");
		assertThat(json.has("timeZoneId")).isFalse();
	}

	@Test
	@DisplayName("최근 조회 시각을 UTC Instant 형식으로 반환한다")
	void serializesRecentlyViewedAtAsUtcInstant() {
		RecentlyViewedResponseDto.RecentlyViewedAccommodationInfo response = RecentlyViewedResponseDto.RecentlyViewedAccommodationInfo
			.builder()
			.viewedAt(Instant.parse("2026-08-12T05:30:00Z"))
			.build();

		JsonNode json = objectMapper.valueToTree(response);

		assertThat(json.path("viewed_at").asString()).isEqualTo("2026-08-12T05:30:00Z");
	}
}
