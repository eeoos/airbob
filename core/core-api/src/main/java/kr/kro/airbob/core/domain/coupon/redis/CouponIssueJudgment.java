package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Instant;
import java.util.Optional;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;

/**
 * 발급 요청 하나의 판정, issueId는 확정됐을 때만 있음
 * judgedAt은 판정에 쓴 Redis 시각, DB로 이어서 판정할 때도 같은 시각 사용
 */
public record CouponIssueJudgment(Result result, Instant judgedAt, Optional<CouponIssueId> issueId) {

	public enum Result {
		/** 발급 확정 */
		CONFIRMED,
		/** 적재 완료 표시가 없어 모든 발급을 멈춤 */
		NOT_READY,
		/** 발급 정보가 없거나 시작 전에 닫혀 있어 DB로 판정 */
		DATABASE_REQUIRED,
		/** 발급 기간이 끝났거나 이벤트가 꺼짐 */
		ENDED,
		NOT_STARTED,
		ALREADY_ISSUED,
		SOLD_OUT,
		/** 설정을 바꾸는 동안 새 발급만 멈춤 */
		CLOSED,
		/** 저장이 30초 넘게 밀려 새 발급만 멈춤 */
		SAVE_DELAYED
	}
}
