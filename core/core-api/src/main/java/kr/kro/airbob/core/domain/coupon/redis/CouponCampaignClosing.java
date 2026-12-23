package kr.kro.airbob.core.domain.coupon.redis;

/**
 * 캠페인을 닫은 순간의 상태, 이 값으로 시작된 뒤의 변경 규칙을 적용할지 정함
 * @param started 발급 시작 시각이 됐는지
 * @param issued 유효한 발급이 있는지, 저장되기 전이거나 격리된 발급 포함
 */
public record CouponCampaignClosing(boolean started, boolean issued) {
}
