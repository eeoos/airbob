package kr.kro.airbob.core.domain.operatoralert.event;

/**
 * 운영자 알림의 종류
 * 외부에서 온 글자가 알림 제목이나 지표 태그가 되지 않도록 닫힌 목록으로 둠
 */
public enum OperatorAlertKind {
	PAYMENT_MANUAL_REVIEW,
	PAYMENT_MANUAL_RESOLUTION,
	PAYMENT_OPERATION_QUARANTINED,
	ACCOMMODATION_INDEX_QUARANTINED,
	ACCOMMODATION_CACHE_QUARANTINED,
	COUPON_ISSUE_QUARANTINED,
	OUTBOX_BACKLOG_THRESHOLD_EXCEEDED
}
