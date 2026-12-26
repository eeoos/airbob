package kr.kro.airbob.core.api.controller.v1.coupon.response;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.core.io.ClassPathResource;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponCampaignPage;
import kr.kro.airbob.core.domain.coupon.CouponCampaignProjection;
import kr.kro.airbob.core.domain.coupon.CouponIssueStatus;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.MemberCouponProjection;
import kr.kro.airbob.core.domain.coupon.MemberCouponStatus;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import tools.jackson.databind.ObjectMapper;

@Tag("context")
@JsonTest
@DisplayName("쿠폰 캠페인·보유 쿠폰·발급 결과 프론트 공유 JSON 계약")
class CouponResponseDtoJsonTest {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 8, 3, 0); // 한국 시간 12시

	@Autowired
	private ObjectMapper objectMapper;

	@Test
	@DisplayName("캠페인은 발급 상태와 발급·사용 기간을 구분하여 반환한다")
	void campaignContractIncludesAllIssuanceStatesAndSeparatePeriods() throws Exception {
		List<Coupon> campaigns = List.of(
			coupon(10, "발급 예정 쿠폰").issueStartAt(NOW.plusHours(1)).eventDate(LocalDate.of(2026, 9, 8)).build(),
			coupon(11, "발급 중 쿠폰").build(),
			coupon(12, "매진 쿠폰").build());

		assertContract("coupon-campaigns.json", new CouponResponseDto.CouponInfos(campaigns.stream()
			.map(coupon -> CouponResponseDto.CouponInfo
				.from(CouponCampaignPage.Item.of(campaign(coupon, coupon.getId() == 12 ? 10 : 9), NOW)))
			.toList(),
			new CursorResponse.PageInfo(false, null, campaigns.size())));
	}

	@Test
	@DisplayName("보유 쿠폰은 매진·발급 종료와 무관하게 사용 상태를 반환한다")
	void memberContractSeparatesOwnershipFromCampaignAvailability() throws Exception {
		List<MemberCouponProjection> owned = List.of(
			owned(coupon(12, "매진 쿠폰").usableFrom(NOW).build(), MemberCouponStatus.AVAILABLE),
			owned(coupon(13, "사용 예정 쿠폰").usableFrom(NOW.plusHours(1)).build(), MemberCouponStatus.UPCOMING),
			owned(coupon(14, "사용 완료 쿠폰").build(), MemberCouponStatus.USED),
			owned(coupon(15, "만료 쿠폰").usableUntil(NOW).build(), MemberCouponStatus.EXPIRED),
			owned(coupon(16, "발급 종료 보유 쿠폰").issueEndAt(NOW).build(), MemberCouponStatus.AVAILABLE));

		assertContract("member-coupons.json", new CouponResponseDto.MemberCouponInfos(owned.stream()
			.map(CouponResponseDto.MemberCouponInfo::from)
			.toList(),
			new CursorResponse.PageInfo(false, null, owned.size())));
	}

	@Test
	@DisplayName("발급 결과는 저장됨·저장 중·발급 안 됨 세 상태뿐이다")
	void issueStatusContractHasThreeStates() throws Exception {
		assertContract("coupon-issue-status.json", Arrays.stream(CouponIssueStatus.values())
			.collect(Collectors.toMap(CouponIssueStatus::name, CouponResponseDto.IssueStatus::new)));
	}

	private void assertContract(String name, Object response) throws Exception {
		try (var fixture = new ClassPathResource("contracts/" + name).getInputStream()) {
			assertThat(objectMapper.readTree(objectMapper.writeValueAsString(response)))
				.isEqualTo(objectMapper.readTree(fixture));
		}
	}

	private Coupon.CouponBuilder<?, ?> coupon(long id, String name) {
		return Coupon.builder().id(id).promotionId(1L).eventDate(LocalDate.of(2026, 9, 7)).name(name)
			.discountType(DiscountType.FIXED_AMOUNT)
			.discountValue(10_000).minPaymentPrice(50_000)
			.issueStartAt(NOW.minusDays(1)).issueEndAt(NOW.plusDays(1))
			.usableFrom(NOW.minusDays(1)).usableUntil(NOW.plusMonths(1))
			.isActive(true).totalQuantity(10);
	}

	private MemberCouponProjection owned(Coupon coupon, MemberCouponStatus status) {
		return new MemberCouponProjection(coupon.getId() + 100, NOW,
			coupon.getId(), coupon.getName(), coupon.getDescription(),
			coupon.getDiscountType(), coupon.getDiscountValue(), coupon.getMinPaymentPrice(),
			coupon.getMaxDiscountAmount(), coupon.getUsableFrom(), coupon.getUsableUntil(), status);
	}

	private CouponCampaignProjection campaign(Coupon coupon, int savedCount) {
		return new CouponCampaignProjection(coupon.getId(), coupon.getName(), coupon.getDescription(),
			coupon.getDiscountType(), coupon.getDiscountValue(), coupon.getMinPaymentPrice(),
			coupon.getMaxDiscountAmount(), coupon.getIssueStartAt(), coupon.getIssueEndAt(),
			coupon.getUsableFrom(), coupon.getUsableUntil(), coupon.getTotalQuantity(), savedCount,
			coupon.getEventDate());
	}
}
