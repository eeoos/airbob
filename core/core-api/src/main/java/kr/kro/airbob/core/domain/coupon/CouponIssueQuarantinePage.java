package kr.kro.airbob.core.domain.coupon;

import java.util.List;

import kr.kro.airbob.core.support.cursor.dto.CursorResponse;

/** 격리된 적이 있는 발급 목록 한 페이지, 최근에 격리된 순서 */
public record CouponIssueQuarantinePage(
	List<CouponIssueQuarantineProjection> quarantines,
	CursorResponse.PageInfo pageInfo) {
}
