package kr.kro.airbob.core.domain.coupon;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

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

	/** 저장도 취소도 끝나지 않은 격리 기록, 이 발급은 회원에게 아직 저장 중 */
	private static final Set<CouponIssueQuarantineStatus> UNFINISHED_QUARANTINES = EnumSet.of(
		CouponIssueQuarantineStatus.QUARANTINED, CouponIssueQuarantineStatus.RETRYING,
		CouponIssueQuarantineStatus.CANCELING);

	private final CouponRepository couponRepository;
	private final MemberCouponRepository memberCouponRepository;
	private final CouponIssueQuarantineRepository quarantineRepository;

	public LocalDateTime readDatabaseNow() {
		return couponRepository.findDatabaseUtcNow();
	}

	/** 회원에게 보이는 캠페인(이벤트가 켜짐, 활성, 재고 준비됨, 종료 전), 아니면 있는 캠페인이어도 없는 캠페인과 같은 오류 */
	public Coupon readVisible(Long couponId, LocalDateTime now) {
		return couponRepository.findByIdInActivePromotion(couponId)
			.filter(coupon -> coupon.needsIssuanceRecordAt(now))
			.orElseThrow(() -> new CoreException(ErrorType.COUPON_NOT_FOUND));
	}

	/** 회원에게 숨기지 않은 캠페인(활성, 재고 준비됨), 발급이 끝난 캠페인 포함 */
	public Coupon readPrepared(Long couponId) {
		return couponRepository.findById(couponId).filter(Coupon::isIssuancePrepared)
			.orElseThrow(() -> new CoreException(ErrorType.COUPON_NOT_FOUND));
	}

	/**
	 * 쿠폰 전용 Redis에 발급 정보가 없는 캠페인의 발급 상태
	 * 따로 읽는 사이에 저장된 발급을 놓치지 않도록 한 트랜잭션의 같은 시점에서 읽음
	 * @return 발급이 끝나지 않았는데 기록이 없으면 발급됐는지 알 수 없으므로 빈 값
	 */
	@Transactional(readOnly = true)
	public Optional<CouponIssueStatus> findIssueStatus(Long couponId, Long memberId) {
		Coupon coupon = readPrepared(couponId);
		if (memberCouponRepository.existsByMemberIdAndCouponId(memberId, couponId)) {
			return Optional.of(CouponIssueStatus.SAVED);
		}
		if (quarantineRepository.existsByMemberIdAndCouponIdAndStatusIn(memberId, couponId, UNFINISHED_QUARANTINES)) {
			return Optional.of(CouponIssueStatus.SAVING);
		}
		return readDatabaseNow().isBefore(coupon.getIssueEndAt())
			? Optional.empty()
			: Optional.of(CouponIssueStatus.NOT_ISSUED);
	}

	/** 관리자 변경용으로 쿠폰 정책을 FOR UPDATE로 잠금 */
	public Coupon readForUpdate(Long couponId) {
		return couponRepository.findByIdForUpdate(couponId)
			.orElseThrow(() -> new CoreException(ErrorType.COUPON_NOT_FOUND));
	}

	/** 이벤트를 켜고 끌 때 발급을 멈출 회차(활성, 재고 준비됨, 종료 전)의 ID, ID 순서 */
	public List<Long> readUnendedIds(Long promotionId) {
		return couponRepository.findUnendedIdsByPromotionId(promotionId, readDatabaseNow());
	}

	public long countIssued(Long couponId) {
		return memberCouponRepository.countByCouponId(couponId);
	}

	/** 저장하는 트랜잭션이 함께 올려 둔 발급 수, 회원이 볼 발급 상태에 쓰며 보유 쿠폰 행을 세지 않음 */
	public int countSaved(Long couponId) {
		return couponRepository.findSavedCount(couponId).orElse(0);
	}

	/** 여러 회차의 저장된 발급 수를 한 번에 읽어 회차 ID별로 반환, 저장된 발급이 없는 회차는 0 */
	public Map<Long, Integer> countSavedByCouponId(List<Long> couponIds) {
		Map<Long, Integer> savedCounts = new HashMap<>();
		couponIds.forEach(couponId -> savedCounts.put(couponId, 0));
		couponRepository.findSavedCounts(couponIds)
			.forEach(saved -> savedCounts.put(saved.getCouponId(), saved.getSavedCount()));
		return savedCounts;
	}

	/** 이벤트 날짜가 두 날 사이(두 날 포함)인 이벤트의 회차, 이벤트 날짜 오름차순 */
	public List<Coupon> readPromotionCoupons(Long promotionId, LocalDate from, LocalDate to) {
		return couponRepository.findAllByPromotionIdAndEventDateBetweenOrderByEventDate(promotionId, from, to);
	}

	/** 이벤트 날짜가 그날이거나 그 뒤인 이벤트의 회차, 활성 여부와 재고 준비 여부는 보지 않음 */
	public List<Coupon> readPromotionCouponsFrom(Long promotionId, LocalDate from) {
		return couponRepository.findAllByPromotionIdAndEventDateGreaterThanEqual(promotionId, from);
	}

	/** 이벤트의 그날 회차, 활성 여부와 재고 준비 여부는 보지 않음 */
	public Optional<Coupon> findPromotionCoupon(Long promotionId, LocalDate eventDate) {
		return couponRepository.findByPromotionIdAndEventDate(promotionId, eventDate);
	}

	/** 이벤트의 그날부터 회차가 없는 첫 날짜, 활성 여부는 보지 않음 */
	public LocalDate readFirstDateWithoutCoupon(Long promotionId, LocalDate from) {
		LocalDate date = from;
		for (LocalDate eventDate : couponRepository.findEventDatesFrom(promotionId, from)) {
			if (!eventDate.equals(date)) {
				break;
			}
			date = date.plusDays(1);
		}
		return date;
	}

	/** 이벤트에 회차가 하나라도 있는지, 비활성이거나 끝난 회차 포함 */
	public boolean existsByPromotionId(Long promotionId) {
		return couponRepository.existsByPromotionId(promotionId);
	}

	/** 이벤트에 그 기간(두 날 포함) 밖의 회차가 있는지 */
	public boolean existsOutsidePeriod(Long promotionId, LocalDate startDate, LocalDate endDate) {
		return couponRepository.existsOutsidePeriod(promotionId, startDate, endDate);
	}

	/**
	 * 회원의 보유 쿠폰
	 * now는 보유 상태와 필터의 판단 기준, filterType이 null이면 모든 보유 상태
	 */
	public Slice<MemberCouponProjection> readMemberCoupons(
		Long memberId, CursorRequest.CursorPageRequest request, MemberCouponFilterType filterType, LocalDateTime now) {
		return memberCouponRepository.findByMemberIdWithCursor(
			memberId, request.lastId(), request.lastCreatedAt(), filterType, now, PageRequest.of(0, request.size()));
	}

	public Slice<CouponIssueQuarantineProjection> readIssueQuarantines(
		CouponIssueQuarantineStatus status, CursorRequest.CursorPageRequest request) {
		return quarantineRepository.findAllWithCursor(status, request.lastId(),
			CouponTime.toInstant(request.lastCreatedAt()), PageRequest.of(0, request.size()));
	}
}
