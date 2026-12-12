package kr.kro.airbob.core.domain.coupon;

import java.time.LocalDateTime;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.repository.CouponIssueUnitStore;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * 쿠폰 발급 시도 한 번의 데이터 작업. 트랜잭션은 {@link CouponSkipLockedIssueService}가 시도마다 새로 연다
 * (REPEATABLE_READ, 1초 제한).
 */
@Component
@RequiredArgsConstructor
public class CouponIssuer {

	private final CouponRepository coupons;
	private final CouponIssueUnitStore units;
	private final MemberCouponRepository memberCoupons;
	private final MemberReader members;

	/**
	 * 정책을 FOR SHARE NOWAIT로 읽고, SKIP LOCKED로 잡은 재고 한 개를 지우며 회원 쿠폰을 저장한다.
	 * 잡을 재고가 없으면 {@link NoAvailableUnitException}을 던져 시도 전체를 롤백한다.
	 */
	public void issue(Long couponId, Long memberId) {
		// OSIV는 새로 시작한 트랜잭션에서도 1차 캐시 엔티티를 남길 수 있음
		// 잠금으로 읽는 정책은 이번 시도의 DB 상태를 반영해야 함
		units.clearPersistenceContext();
		Coupon coupon = coupons.findByIdForShareNowait(couponId)
			.orElseThrow(() -> new CoreException(ErrorType.COUPON_NOT_FOUND));
		LocalDateTime now = units.databaseNow();
		validateListed(coupon, now);
		validateIssueOpen(coupon, now);
		if (memberCoupons.existsByMemberIdAndCouponId(memberId, couponId))
			throw new CoreException(ErrorType.COUPON_ALREADY_ISSUED);
		var unit = units.lockAvailable(couponId).orElseThrow(NoAvailableUnitException::new);
		units.consume(couponId, unit);
		memberCoupons.saveAndFlush(MemberCoupon.issue(members.readReference(memberId), coupon));
	}

	/**
	 * 롤백된 시도 뒤 새 스냅샷에서 목록에 없는 캠페인, 이미 발급, 발급 불가, 매진을 이 순서로 가려 던진다.
	 * 아무것도 던지지 않으면 재시도할 수 있는 경합이다.
	 */
	public void classifyFailedAttempt(Long couponId, Long memberId) {
		units.clearPersistenceContext();
		Coupon coupon = coupons.findById(couponId).orElseThrow(() -> new CoreException(ErrorType.COUPON_NOT_FOUND));
		LocalDateTime now = units.databaseNow();
		validateListed(coupon, now);
		if (memberCoupons.existsByMemberIdAndCouponId(memberId, couponId))
			throw new CoreException(ErrorType.COUPON_ALREADY_ISSUED);
		validateIssueOpen(coupon, now);
		if (!units.hasRemaining(couponId))
			throw new CoreException(ErrorType.COUPON_SOLD_OUT);
	}

	// 목록에 없는 캠페인(비활성, 종료, 재고 미준비)은 존재와 상태를 드러내지 않도록 없는 캠페인과 같은 CP001
	private void validateListed(Coupon coupon, LocalDateTime now) {
		if (!coupon.isListedAt(now))
			throw new CoreException(ErrorType.COUPON_NOT_FOUND);
	}

	// 목록에 나오는 캠페인 중 시작 전이거나 수량이 없는 과거 데이터
	private void validateIssueOpen(Coupon coupon, LocalDateTime now) {
		if (coupon.getTotalQuantity() == null || coupon.getTotalQuantity() < 1 || !coupon.isIssueOpen(now))
			throw new CoreException(ErrorType.COUPON_NOT_ISSUABLE);
	}

	/** SKIP LOCKED로 잡을 재고가 없다. 매진인지 경합인지는 {@link #classifyFailedAttempt}가 가린다. */
	static final class NoAvailableUnitException extends RuntimeException {}
}
