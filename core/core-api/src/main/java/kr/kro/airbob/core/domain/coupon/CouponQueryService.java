package kr.kro.airbob.core.domain.coupon;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.support.cursor.dto.CouponCampaignCursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CouponQueryService {

	private final CouponReader couponReader;
	private final CouponTimeProvider timeProvider;
	private final CursorPageInfoCreator cursorPageInfoCreator;

	@Transactional(readOnly = true)
	public CouponCampaignPage getCouponCampaigns(CursorRequest.CouponCampaignCursorPageRequest request) {
		LocalDateTime now = couponReader.readDatabaseNow();
		Slice<CouponCampaignProjection> slice = couponReader.readCampaigns(now, request);
		List<CouponCampaignPage.Item> campaigns = slice.getContent().stream()
			.map(coupon -> CouponCampaignPage.Item.of(coupon, now))
			.toList();
		CursorResponse.PageInfo pageInfo = cursorPageInfoCreator.createPageInfo(
			slice.getContent(), slice.hasNext(),
			coupon -> new CouponCampaignCursorData(coupon.id(), coupon.issueStartAt()));
		return new CouponCampaignPage(campaigns, pageInfo);
	}

	@Transactional(readOnly = true)
	public MemberCouponPage getMyCoupons(Long memberId, CursorRequest.CursorPageRequest request) {
		LocalDateTime now = timeProvider.now();
		Slice<MemberCouponProjection> slice = couponReader.readMemberCoupons(memberId, request);
		List<MemberCouponPage.Item> coupons = slice.getContent().stream()
			.map(memberCoupon -> MemberCouponPage.Item.of(memberCoupon, now))
			.toList();
		CursorResponse.PageInfo pageInfo = cursorPageInfoCreator.createPageInfo(
			slice.getContent(), slice.hasNext(), MemberCouponProjection::memberCouponId,
			MemberCouponProjection::createdAt);
		return new MemberCouponPage(coupons, pageInfo);
	}

	/** 커서의 시각은 격리 시각, status가 null이면 모든 처리 상태 */
	@Transactional(readOnly = true)
	public CouponIssueQuarantinePage getIssueQuarantines(CouponIssueQuarantineStatus status,
		CursorRequest.CursorPageRequest request) {
		Slice<CouponIssueQuarantineProjection> slice = couponReader.readIssueQuarantines(status, request);
		CursorResponse.PageInfo pageInfo = cursorPageInfoCreator.createPageInfo(
			slice.getContent(), slice.hasNext(), CouponIssueQuarantineProjection::id,
			quarantine -> CouponTime.toUtc(quarantine.quarantinedAt()));
		return new CouponIssueQuarantinePage(slice.getContent(), pageInfo);
	}
}
