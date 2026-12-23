package kr.kro.airbob.core.domain.coupon;

import java.util.List;

/**
 * 발급 묶음의 저장 결과
 * @param saved 이번에 저장했거나 이미 저장돼 있던 발급
 * @param closed 격리됐거나 취소된 뒤 다시 와서 저장하지 않은 발급
 * @param unsavable 저장할 수 없는 발급, 받은 순서
 */
record CouponIssueSaveResult(
	List<CouponIssueId> saved,
	List<CouponIssueId> closed,
	List<UnsavableCouponIssue> unsavable) {
}
