package kr.kro.airbob.core.domain.coupon;

import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssueMetricRecorder;
import kr.kro.airbob.core.domain.coupon.repository.CouponIssueBatchWriter;
import kr.kro.airbob.core.domain.coupon.repository.CouponIssueQuarantineRepository;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.domain.member.MemberReader;
import lombok.RequiredArgsConstructor;

/**
 * 확정된 발급 묶음을 한 트랜잭션으로 저장하는 구현 컴포넌트
 */
@Component
@RequiredArgsConstructor
public class CouponIssueSaver {

	private final CouponRepository couponRepository;
	private final MemberCouponRepository memberCouponRepository;
	private final CouponIssueQuarantineRepository quarantineRepository;
	private final CouponIssueBatchWriter batchWriter;
	private final MemberReader memberReader;
	private final CouponIssueMetricRecorder metricRecorder;
	private final Clock clock;

	/**
	 * 이미 저장된 발급과 격리된 발급을 거르고 나머지를 한 번에 저장
	 * 없는 회원이나 겹친 번호가 섞이면 무결성 예외로 묶음 전체를 롤백, 어느 발급인지는 한 건씩 불러 찾음
	 * @throws org.springframework.dao.DataIntegrityViolationException 유일 키나 외래 키 위반
	 */
	@Transactional
	public CouponIssueSaveResult save(List<CouponIssueId> issueIds) {
		// DB가 오래 멈추면 다시 발행한 사본이 원본과 한 묶음에 들어옴
		List<CouponIssueId> distinctIssueIds = issueIds.stream().distinct().toList();
		Set<Long> memberIds = distinctIssueIds.stream().map(CouponIssueId::memberId).collect(toSet());
		Set<Long> couponIds = distinctIssueIds.stream().map(CouponIssueId::couponId).collect(toSet());
		Set<Holder> holders = findHolders(memberIds, couponIds);
		Map<CouponIssueId, CouponIssueQuarantine> quarantines = quarantineRepository
			.findAllByMemberIdInAndCouponIdIn(memberIds, couponIds).stream()
			.collect(toMap(CouponIssueQuarantine::toIssueId, Function.identity()));
		Map<Long, Coupon> coupons = couponRepository.findAllById(couponIds).stream()
			.collect(toMap(Coupon::getId, Function.identity()));

		List<CouponIssueId> saved = new ArrayList<>();
		List<CouponIssueId> closed = new ArrayList<>();
		List<UnsavableCouponIssue> unsavable = new ArrayList<>();
		List<CouponIssueId> newIssueIds = new ArrayList<>();
		for (CouponIssueId issueId : distinctIssueIds) {
			CouponIssueQuarantine quarantine = quarantines.get(issueId);
			Coupon coupon = coupons.get(issueId.couponId());
			if (holders.contains(new Holder(issueId.memberId(), issueId.couponId()))) {
				saved.add(issueId);
			} else if (quarantine != null && !quarantine.isAwaitingSave()) {
				closed.add(issueId);
			} else if (coupon == null) {
				unsavable.add(new UnsavableCouponIssue(issueId, CouponIssueQuarantineCause.COUPON_NOT_FOUND));
			} else if (coupon.getTotalQuantity() != null && issueId.issueNumber() > coupon.getTotalQuantity()) {
				unsavable.add(new UnsavableCouponIssue(issueId, CouponIssueQuarantineCause.OVER_TOTAL_QUANTITY));
			} else {
				newIssueIds.add(issueId);
			}
		}

		int alreadySaved = saved.size();
		insert(newIssueIds);
		saved.addAll(newIssueIds);
		saved.stream().map(quarantines::get).filter(quarantine -> quarantine != null)
			.forEach(CouponIssueQuarantine::markSaved);
		metricRecorder.recordDuplicateDeliveries(issueIds.size() - distinctIssueIds.size() + alreadySaved);
		return new CouponIssueSaveResult(saved, closed, unsavable);
	}

	/** 이미 저장된 발급만 고름, 저장할 때처럼 그 회원이 그 캠페인의 쿠폰을 가졌으면 저장된 것 */
	@Transactional(readOnly = true)
	public List<CouponIssueId> findSaved(List<CouponIssueId> issueIds) {
		Set<Holder> holders = findHolders(
			issueIds.stream().map(CouponIssueId::memberId).collect(toSet()),
			issueIds.stream().map(CouponIssueId::couponId).collect(toSet()));
		return issueIds.stream()
			.filter(issueId -> holders.contains(new Holder(issueId.memberId(), issueId.couponId())))
			.toList();
	}

	/**
	 * 한 건만 저장해도 무결성 예외가 난 발급의 원인
	 * 그사이 같은 발급이 저장됐거나 원인이 사라졌으면 빈 값, 다시 시도하면 저장되거나 건너뜀
	 */
	@Transactional(readOnly = true)
	public Optional<CouponIssueQuarantineCause> findUnsavableCause(CouponIssueId issueId) {
		if (memberCouponRepository.existsByMemberIdAndCouponId(issueId.memberId(), issueId.couponId())) {
			return Optional.empty();
		}
		if (!memberReader.exists(issueId.memberId())) {
			return Optional.of(CouponIssueQuarantineCause.MEMBER_NOT_FOUND);
		}
		if (!couponRepository.existsById(issueId.couponId())) {
			return Optional.of(CouponIssueQuarantineCause.COUPON_NOT_FOUND);
		}
		if (memberCouponRepository.existsByCouponIdAndIssueNumber(issueId.couponId(), issueId.issueNumber())) {
			return Optional.of(CouponIssueQuarantineCause.NUMBER_CONFLICT);
		}
		return Optional.empty();
	}

	private Set<Holder> findHolders(Set<Long> memberIds, Set<Long> couponIds) {
		return memberCouponRepository.findHolders(memberIds, couponIds).stream()
			.map(holder -> new Holder(holder.getMemberId(), holder.getCouponId()))
			.collect(toSet());
	}

	private void insert(List<CouponIssueId> issueIds) {
		if (issueIds.isEmpty()) {
			return;
		}
		Instant savedAt = clock.instant();
		batchWriter.insertAll(issueIds, savedAt);
		TreeMap<Long, Integer> increases = new TreeMap<>();
		issueIds.forEach(issueId -> increases.merge(issueId.couponId(), 1, Integer::sum));
		batchWriter.increaseSavedCounts(increases);
		// 무결성 예외로 되돌린 묶음은 여기까지 오지 않아 한 건씩 다시 저장할 때만 기록
		issueIds.forEach(issueId -> metricRecorder.recordSaveDelay(Duration.between(issueId.issuedAt(), savedAt)));
	}

	private record Holder(long memberId, long couponId) {
	}
}
