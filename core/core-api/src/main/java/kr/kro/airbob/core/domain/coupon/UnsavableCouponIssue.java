package kr.kro.airbob.core.domain.coupon;

/**
 * 다시 해도 저장할 수 없는 발급과 그 원인
 */
public record UnsavableCouponIssue(CouponIssueId issueId, CouponIssueQuarantineCause cause) {
}
