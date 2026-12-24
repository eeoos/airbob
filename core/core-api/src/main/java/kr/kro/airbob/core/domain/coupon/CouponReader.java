package kr.kro.airbob.core.domain.coupon;

import java.time.LocalDateTime;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.repository.CouponIssueQuarantineRepository;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * 쿠폰 정책과 발급 내역, 격리된 발급의 조회 구현 컴포넌트
 * 발급 판단에 쓰는 시각은 MySQL UTC 시각
 */
@Component
@RequiredArgsConstructor
public class CouponReader {

	private final CouponRepository couponRepository;
	private final MemberCouponRepository memberCouponRepository;
	private final CouponIssueQuarantineRepository quarantineRepository;

	public LocalDateTime readDatabaseNow() {
		return couponRepository.findDatabaseUtcNow();
	}

	/** 캠페인 목록에 나오는 캠페인, 아니면 있는 캠페인이어도 없는 캠페인과 같은 오류 */
	public Coupon readListed(Long couponId, LocalDateTime now) {
		return couponRepository.findById(couponId).filter(coupon -> coupon.isListedAt(now))
			.orElseThrow(() -> new CoreException(ErrorType.COUPON_NOT_FOUND));
	}

	/** 관리자 변경용으로 쿠폰 정책을 FOR UPDATE로 잠금 */
	public Coupon readForUpdate(Long couponId) {
		return couponRepository.findByIdForUpdate(couponId)
			.orElseThrow(() -> new CoreException(ErrorType.COUPON_NOT_FOUND));
	}

	public long countIssued(Long couponId) {
		return memberCouponRepository.countByCouponId(couponId);
	}

	public Slice<CouponCampaignProjection> readCampaigns(
		LocalDateTime now, CursorRequest.CouponCampaignCursorPageRequest request) {
		return couponRepository.findCampaignsWithCursor(
			now, request.lastId(), request.lastIssueStartAt(), PageRequest.of(0, request.size()));
	}

	public Slice<MemberCouponProjection> readMemberCoupons(Long memberId, CursorRequest.CursorPageRequest request) {
		return memberCouponRepository.findByMemberIdWithCursor(
			memberId, request.lastId(), request.lastCreatedAt(), PageRequest.of(0, request.size()));
	}

	public Slice<CouponIssueQuarantineProjection> readIssueQuarantines(
		CouponIssueQuarantineStatus status, CursorRequest.CursorPageRequest request) {
		return quarantineRepository.findAllWithCursor(status, request.lastId(),
			CouponTime.toInstant(request.lastCreatedAt()), PageRequest.of(0, request.size()));
	}
}
