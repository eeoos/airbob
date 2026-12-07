package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponseDto;
import kr.kro.airbob.core.api.controller.v1.review.response.ReviewResponseDto;
import kr.kro.airbob.core.api.controller.v1.wishlist.response.WishlistAccommodationResponseDto;
import kr.kro.airbob.core.api.controller.v1.wishlist.response.WishlistResponseDto;

@Tag("context")
@JsonTest
@DisplayName("절대 시각 API 응답 계약 테스트")
class UtcResponseJsonTest {

	private static final Instant OCCURRED_AT = Instant.parse("2026-08-12T05:30:00Z");

	@Autowired
	private ObjectMapper objectMapper;

	@Test
	@DisplayName("숙소, 리뷰, 위시리스트의 절대 시각은 Z가 붙은 UTC로 반환한다")
	void serializesAbsoluteTimesWithUtcOffset() {
		AccommodationResponseDto.HostAccommodationInfo accommodation = AccommodationResponseDto.HostAccommodationInfo
			.builder().createdAt(OCCURRED_AT).build();
		ReviewResponseDto.ReviewInfo review = new ReviewResponseDto.ReviewInfo(
			1L, 5, "좋아요", OCCURRED_AT, null, List.of());
		WishlistResponseDto.WishlistInfo wishlist = WishlistResponseDto.WishlistInfo.builder()
			.createdAt(OCCURRED_AT)
			.build();
		WishlistAccommodationResponseDto.WishlistAccommodationInfo wishlistAccommodation = new WishlistAccommodationResponseDto.WishlistAccommodationInfo(
			1L, null, OCCURRED_AT, null, null, null, true);

		assertUtc(accommodation, "created_at", "createdAt");
		assertUtc(review, "reviewed_at", "reviewedAt");
		assertUtc(wishlist, "created_at", "createdAt");
		assertUtc(wishlistAccommodation, "created_at", "createdAt");
	}

	private void assertUtc(Object value, String fieldName, String camelCaseFieldName) {
		JsonNode json = objectMapper.valueToTree(value);
		assertThat(json.path(fieldName).asText()).isEqualTo("2026-08-12T05:30:00Z");
		assertThat(json.has(camelCaseFieldName)).isFalse();
	}
}
