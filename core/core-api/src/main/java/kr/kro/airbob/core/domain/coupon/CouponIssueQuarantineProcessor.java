package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.repository.CouponIssueQuarantineRepository;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * 격리된 발급의 저장 대기 정리, 다시 저장과 취소의 단계마다의 구현 컴포넌트
 * 처리 상태를 먼저 커밋해, 도중에 멈춰도 그 상태를 읽어 이어서 끝냄
 */
@Component
@RequiredArgsConstructor
public class CouponIssueQuarantineProcessor {

	private final CouponIssueQuarantineRepository quarantineRepository;
	private final CouponRepository couponRepository;
	private final MemberCouponRepository memberCouponRepository;
	private final CouponIssuanceStore store;

	/**
	 * @throws CoreException 없는 식별자면 COUPON_ISSUE_QUARANTINE_NOT_FOUND, 지금 격리된 발급이 아니면 COUPON_ISSUE_NOT_QUARANTINED
	 */
	@Transactional
	public void startRetrying(Long quarantineId, Instant publishAt) {
		readForUpdate(quarantineId).retry(publishAt);
	}

	/**
	 * 발행 시각이 된 발급을 저장 대기에 넣고 반환
	 * 행을 잠근 채 넣어야 그사이 저장되거나 다시 격리된 발급이 저장 대기에 남지 않음, 남으면 모든 캠페인의 발급이 멈춤
	 */
	@Transactional
	public List<CouponIssueId> preparePublish(Instant now, int limit) {
		List<Long> dueIds = quarantineRepository.findPublishDueIds(now, Limit.of(limit));
		if (dueIds.isEmpty()) {
			return List.of();
		}
		List<CouponIssueId> issueIds = quarantineRepository.findAllByIdForUpdate(dueIds).stream()
			.filter(quarantine -> quarantine.isPublishDue(now))
			.map(CouponIssueQuarantine::toIssueId)
			.toList();
		store.waitForSave(issueIds);
		return issueIds;
	}

	/**
	 * 격리된 발급을 저장 대기에서 제거, 그사이 다시 저장을 요청했거나 저장된 발급은 그대로 둠
	 * 행을 잠근 채 지워야 preparePublish가 새로 넣은 저장 대기를 지우지 않음
	 * 지우면 저장이 밀려도 드러나지 않고, 저장됨 표시가 실패했을 때 이어서 표시할 수 없음
	 */
	@Transactional
	public void stopWaiting(CouponIssueId issueId) {
		quarantineRepository.findByIssueForUpdate(issueId.memberId(), issueId.couponId(), issueId.issuedAt())
			.filter(CouponIssueQuarantine::isExcludedFromSaving)
			.ifPresent(quarantine -> store.quarantine(issueId));
	}

	/** 발행하는 사이 저장됐거나, 다시 격리돼 또 다시 저장을 요청한 발급은 그대로 둠 */
	@Transactional
	public void postponePublish(List<CouponIssueId> issueIds, Instant preparedAt, Instant publishAt) {
		for (CouponIssueId issueId : issueIds) {
			quarantineRepository.findByIssueForUpdate(issueId.memberId(), issueId.couponId(), issueId.issuedAt())
				.filter(quarantine -> quarantine.isPublishDue(preparedAt))
				.ifPresent(quarantine -> quarantine.postponePublish(publishAt));
		}
	}

	/**
	 * 취소하기로 정하고 사유를 남김
	 * Redis를 먼저 바꾸면 번호가 다른 회원에게 간 뒤에도 다시 저장할 수 있어 총수량을 넘음
	 * @return 캠페인 ID
	 * @throws CoreException 없는 식별자면 COUPON_ISSUE_QUARANTINE_NOT_FOUND, 지금 격리된 발급이 아니면 COUPON_ISSUE_NOT_QUARANTINED
	 */
	@Transactional
	public Long startCanceling(Long quarantineId, String reason) {
		CouponIssueQuarantine quarantine = readForUpdate(quarantineId);
		quarantine.startCanceling(reason);
		return quarantine.getCouponId();
	}

	@Transactional(readOnly = true)
	public List<Long> readCancelingCouponIds() {
		return quarantineRepository.findCouponIdsByStatus(CouponIssueQuarantineStatus.CANCELING);
	}

	/**
	 * 한 캠페인의 취소 중인 발급을 모두 Redis에서 없던 것으로 되돌리고 취소됨으로 변경
	 * 같은 번호를 쓰는 발급은 한 번에 되돌림, 하나씩 하면 도중에 멈췄다 이어질 때 번호가 두 번 돌아오거나 아예 돌아오지 않음
	 */
	@Transactional
	public void finishCanceling(Long couponId) {
		List<CouponIssueQuarantine> quarantines = quarantineRepository.findAllByCouponIdForUpdate(couponId);
		Set<Integer> heldNumbers = quarantines.stream()
			.filter(CouponIssueQuarantine::isUnsettled)
			.map(CouponIssueQuarantine::getIssueNumber)
			.collect(Collectors.toSet());
		// 총수량을 넘는 번호는 Redis의 총수량이 DB보다 클 때 생기므로 DB의 총수량으로 판단
		Optional<Integer> totalQuantity = couponRepository.findById(couponId).map(Coupon::getTotalQuantity);
		quarantines.stream()
			.filter(CouponIssueQuarantine::isCanceling)
			.collect(Collectors.groupingBy(CouponIssueQuarantine::getIssueNumber))
			.forEach((issueNumber, canceling) -> {
				boolean numberReusable = !heldNumbers.contains(issueNumber)
					&& totalQuantity.filter(total -> issueNumber > total).isEmpty()
					&& !memberCouponRepository.existsByCouponIdAndIssueNumber(couponId, issueNumber);
				store.cancel(canceling.stream().map(CouponIssueQuarantine::toIssueId).toList(), numberReusable);
				canceling.forEach(CouponIssueQuarantine::finishCanceling);
			});
	}

	private CouponIssueQuarantine readForUpdate(Long quarantineId) {
		return quarantineRepository.findByIdForUpdate(quarantineId)
			.orElseThrow(() -> new CoreException(ErrorType.COUPON_ISSUE_QUARANTINE_NOT_FOUND));
	}
}
