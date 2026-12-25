package kr.kro.airbob.core.api.controller.v1.coupon.response;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import kr.kro.airbob.core.domain.coupon.CouponCampaignPage;
import kr.kro.airbob.core.domain.coupon.CouponCampaignProjection;
import kr.kro.airbob.core.domain.coupon.CouponIssuanceStatus;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantinePage;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineProjection;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineStatus;
import kr.kro.airbob.core.domain.coupon.CouponIssueStatus;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.MemberCouponPage;
import kr.kro.airbob.core.domain.coupon.MemberCouponProjection;
import kr.kro.airbob.core.domain.coupon.MemberCouponStatus;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class CouponResponseDto {

	public record Create(
		Long id) {
	}

	public record CouponInfo(
		Long id,
		String name,
		String description,
		DiscountType discountType,
		Integer discountValue,
		Integer minPaymentPrice,
		Integer maxDiscountAmount,
		Instant issueStartAt,
		Instant issueEndAt,
		Instant usableFrom,
		Instant usableUntil,
		Integer totalQuantity,
		CouponIssuanceStatus issuanceStatus,
		LocalDate eventDate) {
		public static CouponInfo from(CouponCampaignPage.Item item) {
			CouponCampaignProjection coupon = item.campaign();
			return new CouponInfo(
				coupon.id(),
				coupon.name(),
				coupon.description(),
				coupon.discountType(),
				coupon.discountValue(),
				coupon.minPaymentPrice(),
				coupon.maxDiscountAmount(),
				CouponTime.toInstant(coupon.issueStartAt()),
				CouponTime.toInstant(coupon.issueEndAt()),
				CouponTime.toInstant(coupon.usableFrom()),
				CouponTime.toInstant(coupon.usableUntil()),
				coupon.totalQuantity(),
				item.issuanceStatus(),
				coupon.eventDate());
		}
	}

	public record CouponInfos(
		List<CouponInfo> infos,
		CursorResponse.PageInfo pageInfo) {
		public static CouponInfos from(CouponCampaignPage page) {
			return new CouponInfos(page.campaigns().stream().map(CouponInfo::from).toList(), page.pageInfo());
		}
	}

	public record MemberCouponInfo(
		Long couponId,
		String name,
		String description,
		DiscountType discountType,
		Integer discountValue,
		Integer minPaymentPrice,
		Integer maxDiscountAmount,
		Instant usableFrom,
		Instant usableUntil,
		MemberCouponStatus status) {
		public static MemberCouponInfo from(MemberCouponPage.Item item) {
			MemberCouponProjection coupon = item.coupon();
			return new MemberCouponInfo(
				coupon.couponId(),
				coupon.name(),
				coupon.description(),
				coupon.discountType(),
				coupon.discountValue(),
				coupon.minPaymentPrice(),
				coupon.maxDiscountAmount(),
				CouponTime.toInstant(coupon.usableFrom()),
				CouponTime.toInstant(coupon.usableUntil()),
				item.status());
		}
	}

	public record MemberCouponInfos(
		List<MemberCouponInfo> infos,
		CursorResponse.PageInfo pageInfo) {
		public static MemberCouponInfos from(MemberCouponPage page) {
			return new MemberCouponInfos(page.coupons().stream().map(MemberCouponInfo::from).toList(), page.pageInfo());
		}
	}

	public record IssueStatus(
		CouponIssueStatus status) {
	}

	public record IssueQuarantineInfo(
		Long id,
		Long couponId,
		Long memberId,
		Integer issueNumber,
		CouponIssueQuarantineCause cause,
		CouponIssueQuarantineStatus status,
		String cancelReason,
		Instant quarantinedAt) {
		public static IssueQuarantineInfo from(CouponIssueQuarantineProjection quarantine) {
			return new IssueQuarantineInfo(
				quarantine.id(),
				quarantine.couponId(),
				quarantine.memberId(),
				quarantine.issueNumber(),
				quarantine.cause(),
				quarantine.status(),
				quarantine.cancelReason(),
				quarantine.quarantinedAt());
		}
	}

	public record IssueQuarantineInfos(
		List<IssueQuarantineInfo> infos,
		CursorResponse.PageInfo pageInfo) {
		public static IssueQuarantineInfos from(CouponIssueQuarantinePage page) {
			return new IssueQuarantineInfos(page.quarantines().stream().map(IssueQuarantineInfo::from).toList(),
				page.pageInfo());
		}
	}
}
