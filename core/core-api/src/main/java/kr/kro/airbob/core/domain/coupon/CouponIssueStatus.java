package kr.kro.airbob.core.domain.coupon;

/**
 * 회원 한 명이 한 캠페인에서 받은 발급의 상태
 */
public enum CouponIssueStatus {
	/** 저장됨, 쿠폰함에 나옴 */
	SAVED,
	/** 확정됐고 저장을 기다림, 격리된 발급 포함 */
	SAVING,
	NOT_ISSUED
}
