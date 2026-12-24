package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Duration;

/**
 * 확정됐지만 아직 저장되지 않은 발급의 상태
 * @param count 저장을 기다리는 발급 수
 * @param oldestWait 가장 오래 기다린 발급이 기다린 시간, 없으면 0
 */
public record CouponPendingIssues(long count, Duration oldestWait) {
}
