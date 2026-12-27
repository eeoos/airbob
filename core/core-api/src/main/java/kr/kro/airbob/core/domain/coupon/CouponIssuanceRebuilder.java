package kr.kro.airbob.core.domain.coupon;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.promotion.Promotion;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceTerms;
import kr.kro.airbob.core.domain.coupon.redis.CouponRebuildStore;
import kr.kro.airbob.core.domain.coupon.repository.CouponIssueQuarantineRepository;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.PromotionRepository;
import lombok.RequiredArgsConstructor;

/**
 * 저장된 발급과 격리된 발급으로 한 캠페인의 발급 기록을 되살리는 구현 컴포넌트
 */
@Component
@RequiredArgsConstructor
public class CouponIssuanceRebuilder {

	private static final int LOAD_SIZE = 1_000;

	private final PromotionRepository promotionRepository;
	private final CouponRepository couponRepository;
	private final MemberCouponRepository memberCouponRepository;
	private final CouponIssueQuarantineRepository quarantineRepository;
	private final CouponRebuildStore store;

	/** 발급 기록이 있어야 하는 캠페인, 꺼진 이벤트의 캠페인 포함 */
	@Transactional(readOnly = true)
	public List<CouponIssuanceTerms> findCampaigns() {
		return couponRepository.findAllNeedingIssuanceRecordAt(couponRepository.findDatabaseUtcNow()).stream()
			.map(CouponIssuanceTerms::from)
			.toList();
	}

	/** 격리를 풀어 저장을 기다리는 발급이 있는지 */
	@Transactional(readOnly = true)
	public boolean hasRetryingIssue(List<Long> couponIds) {
		return quarantineRepository.existsByCouponIdInAndStatus(couponIds, CouponIssueQuarantineStatus.RETRYING);
	}

	/**
	 * 이벤트 행, 쿠폰 행, 격리 기록을 차례로 잠근 채 올려, 그사이의 끄기·켜기와 설정 변경, 격리 처리는 되살린 기록에 이어서 반영됨
	 * 잠금을 기다리는 사이 저장된 발급까지 올리도록 READ_COMMITTED 사용
	 * 그사이 발급하지 않게 된 캠페인은 올리지 않고, 꺼진 이벤트의 캠페인은 켤 때 이어서 발급하도록 꺼진 채 올림
	 */
	@Transactional(isolation = Isolation.READ_COMMITTED)
	public void rebuild(long couponId) {
		Optional<Promotion> promotion = promotionRepository.findByCouponIdForShare(couponId);
		couponRepository.findByIdForUpdate(couponId)
			.filter(coupon -> coupon.needsIssuanceRecordAt(couponRepository.findDatabaseUtcNow()))
			.filter(coupon -> store.startLoading(couponId))
			.ifPresent(coupon -> load(CouponIssuanceTerms.from(coupon), !promotion.orElseThrow().isActive()));
	}

	private void load(CouponIssuanceTerms terms, boolean suspended) {
		long couponId = terms.couponId();
		List<CouponIssueQuarantine> quarantines = quarantineRepository.findAllByCouponIdForUpdate(couponId);
		List<CouponIssueId> saved = memberCouponRepository.findIssueIdsByCouponId(couponId);
		List<CouponIssueId> quarantined = findUnsaved(quarantines, saved);

		BitSet usedNumbers = new BitSet(terms.totalQuantity() + 1);
		saved.forEach(issueId -> markUsed(usedNumbers, issueId, terms));
		quarantined.forEach(issueId -> markUsed(usedNumbers, issueId, terms));
		// 비트 자리가 곧 번호, 0번은 쓰지 않음
		int lastNumber = Math.max(usedNumbers.length() - 1, 0);

		forEachPart(saved, part -> store.loadIssues(couponId, part, true));
		forEachPart(quarantined, part -> store.loadIssues(couponId, part, false));
		forEachPart(findGaps(usedNumbers, lastNumber), part -> store.loadReturned(couponId, part));
		store.finishLoading(terms, suspended, lastNumber, quarantined.size(), saved.size() + quarantined.size());
	}

	/** 회원마다 한 건, 이미 저장된 쿠폰이 있는 회원의 격리 기록은 제외 */
	private static List<CouponIssueId> findUnsaved(List<CouponIssueQuarantine> quarantines,
		List<CouponIssueId> saved) {
		Set<Long> holders = saved.stream().map(CouponIssueId::memberId).collect(Collectors.toSet());
		Map<Long, CouponIssueId> unsaved = new LinkedHashMap<>();
		quarantines.stream()
			.filter(CouponIssueQuarantine::isUnsettled)
			.map(CouponIssueQuarantine::toIssueId)
			.filter(issueId -> !holders.contains(issueId.memberId()))
			.forEach(issueId -> unsaved.put(issueId.memberId(), issueId));
		return List.copyOf(unsaved.values());
	}

	// 총수량을 넘는 번호를 쓴 것으로 세면 이어서 총수량을 넘는 번호를 계속 줌
	private static void markUsed(BitSet usedNumbers, CouponIssueId issueId, CouponIssuanceTerms terms) {
		if (issueId.issueNumber() <= terms.totalQuantity()) {
			usedNumbers.set(issueId.issueNumber());
		}
	}

	private static List<Integer> findGaps(BitSet usedNumbers, int lastNumber) {
		List<Integer> gaps = new ArrayList<>();
		for (int number = usedNumbers.nextClearBit(1); number < lastNumber; number = usedNumbers
			.nextClearBit(number + 1)) {
			gaps.add(number);
		}
		return gaps;
	}

	private static <T> void forEachPart(List<T> values, Consumer<List<T>> action) {
		for (int from = 0; from < values.size(); from += LOAD_SIZE) {
			action.accept(values.subList(from, Math.min(from + LOAD_SIZE, values.size())));
		}
	}
}
