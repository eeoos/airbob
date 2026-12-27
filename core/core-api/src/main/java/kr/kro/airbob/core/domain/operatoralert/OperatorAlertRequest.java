package kr.kro.airbob.core.domain.operatoralert;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertKind;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSummaryCode;

/** 이벤트 ID와 이벤트 날짜는 회차 준비 실패 알림에만 있고 다른 알림은 null */
public record OperatorAlertRequest(
	OperatorAlertKind kind,
	UUID subjectUid,
	OperatorAlertSummaryCode summaryCode,
	OperatorAlertSourcePosition sourcePosition,
	Long promotionId,
	LocalDate eventDate,
	UUID occurrenceUid) {
	public OperatorAlertRequest {
		Objects.requireNonNull(kind, "kind must not be null");
		Objects.requireNonNull(subjectUid, "subjectUid must not be null");
		Objects.requireNonNull(summaryCode, "summaryCode must not be null");
		Objects.requireNonNull(sourcePosition, "sourcePosition must not be null");
		Objects.requireNonNull(occurrenceUid, "occurrenceUid must not be null");
	}

	public OperatorAlertRequest(OperatorAlertKind kind, UUID subjectUid, OperatorAlertSummaryCode summaryCode,
		OperatorAlertSourcePosition sourcePosition, UUID occurrenceUid) {
		this(kind, subjectUid, summaryCode, sourcePosition, null, null, occurrenceUid);
	}

	public static OperatorAlertRequest paymentManualReview(UUID operationUid, int manualReviewCount) {
		Objects.requireNonNull(operationUid, "operationUid must not be null");
		if (manualReviewCount <= 0) {
			throw new IllegalArgumentException("manualReviewCount must be positive");
		}
		return new OperatorAlertRequest(
			OperatorAlertKind.PAYMENT_MANUAL_REVIEW,
			operationUid,
			OperatorAlertSummaryCode.PROVIDER_RESULT_UNKNOWN,
			OperatorAlertSourcePosition.none(),
			deterministicUid("PAYMENT_MANUAL_REVIEW:" + operationUid + ":" + manualReviewCount));
	}

	public static OperatorAlertRequest paymentOperationQuarantined(
		UUID operationUid,
		OperatorAlertSourcePosition sourcePosition) {
		return quarantined(
			OperatorAlertKind.PAYMENT_OPERATION_QUARANTINED,
			operationUid,
			OperatorAlertSummaryCode.MESSAGE_PROCESSING_FAILED,
			sourcePosition);
	}

	public static OperatorAlertRequest paymentReconciliationRequested(
		UUID operationUid, long dispatchGeneration) {
		return paymentManualResolution(
			operationUid, dispatchGeneration, OperatorAlertSummaryCode.RECONCILIATION_REQUESTED);
	}

	public static OperatorAlertRequest paymentReconciliationApplied(
		UUID operationUid, long dispatchGeneration) {
		return paymentManualResolution(
			operationUid, dispatchGeneration, OperatorAlertSummaryCode.RECONCILIATION_APPLIED);
	}

	public static OperatorAlertRequest paymentReconciliationDeclined(
		UUID operationUid, long dispatchGeneration) {
		return paymentManualResolution(
			operationUid, dispatchGeneration, OperatorAlertSummaryCode.RECONCILIATION_DECLINED);
	}

	public static OperatorAlertRequest paymentReconciliationReturnedToReview(
		UUID operationUid, long dispatchGeneration) {
		return paymentManualResolution(
			operationUid,
			dispatchGeneration,
			OperatorAlertSummaryCode.RECONCILIATION_RETURNED_TO_REVIEW);
	}

	public static OperatorAlertRequest paymentMarkedNotPaid(
		UUID operationUid, long dispatchGeneration) {
		return paymentManualResolution(
			operationUid, dispatchGeneration, OperatorAlertSummaryCode.PAYMENT_MARKED_NOT_PAID);
	}

	public static OperatorAlertRequest accommodationIndexQuarantined(
		UUID accommodationUid,
		OperatorAlertSourcePosition sourcePosition) {
		return quarantined(
			OperatorAlertKind.ACCOMMODATION_INDEX_QUARANTINED,
			accommodationUid,
			OperatorAlertSummaryCode.INDEX_REFRESH_FAILED,
			sourcePosition);
	}

	public static OperatorAlertRequest accommodationCacheQuarantined(
		OperatorAlertSourcePosition sourcePosition) {
		return quarantined(
			OperatorAlertKind.ACCOMMODATION_CACHE_QUARANTINED,
			null,
			OperatorAlertSummaryCode.CACHE_INVALIDATION_FAILED,
			sourcePosition);
	}

	/** 다시 저장을 요청한 발급은 같은 메시지로 또 격리될 수 있어, 격리한 시각까지 넣어 새 알림으로 구분 */
	public static OperatorAlertRequest couponIssueQuarantined(OperatorAlertSourcePosition sourcePosition,
		Instant quarantinedAt) {
		Objects.requireNonNull(quarantinedAt, "quarantinedAt must not be null");
		OperatorAlertRequest message = couponIssueUnidentified(sourcePosition);
		return new OperatorAlertRequest(
			message.kind(),
			message.subjectUid(),
			message.summaryCode(),
			message.sourcePosition(),
			deterministicUid(message.occurrenceUid() + ":" + quarantinedAt));
	}

	/** 어느 발급인지 몰라 격리 기록이 없으므로, 같은 메시지가 다시 와도 알림이 늘지 않게 메시지 위치로만 구분 */
	public static OperatorAlertRequest couponIssueUnidentified(OperatorAlertSourcePosition sourcePosition) {
		return quarantined(
			OperatorAlertKind.COUPON_ISSUE_QUARANTINED,
			null,
			OperatorAlertSummaryCode.COUPON_ISSUE_SAVE_FAILED,
			sourcePosition);
	}

	public static OperatorAlertRequest couponIssueSaveDelayed(Instant startedAt) {
		return couponIssuanceStopped(OperatorAlertSummaryCode.COUPON_ISSUE_SAVE_DELAYED, "", startedAt);
	}

	public static OperatorAlertRequest couponIssueRecordsLost(Instant startedAt) {
		return couponIssuanceStopped(OperatorAlertSummaryCode.COUPON_ISSUE_RECORDS_LOST, "", startedAt);
	}

	public static OperatorAlertRequest couponCampaignRecordsMissing(long couponId, Instant startedAt) {
		return couponIssuanceStopped(
			OperatorAlertSummaryCode.COUPON_CAMPAIGN_RECORDS_MISSING, ":" + couponId, startedAt);
	}

	public static OperatorAlertRequest couponIssueStoreUnavailable(Instant startedAt) {
		return couponIssuanceStopped(OperatorAlertSummaryCode.COUPON_ISSUE_STORE_UNAVAILABLE, "", startedAt);
	}

	/** 같은 날 여러 번 남겨도 이벤트마다 알림이 하나이도록 이벤트와 이벤트 날짜로만 구분 */
	public static OperatorAlertRequest dailyCouponNotPrepared(Long promotionId, LocalDate eventDate) {
		Objects.requireNonNull(promotionId, "promotionId must not be null");
		Objects.requireNonNull(eventDate, "eventDate must not be null");
		UUID couponUid = deterministicUid(
			OperatorAlertKind.DAILY_COUPON_NOT_PREPARED + ":" + promotionId + ":" + eventDate);
		return new OperatorAlertRequest(
			OperatorAlertKind.DAILY_COUPON_NOT_PREPARED,
			couponUid,
			OperatorAlertSummaryCode.DAILY_COUPON_NOT_PREPARED,
			OperatorAlertSourcePosition.none(),
			promotionId,
			eventDate,
			couponUid);
	}

	/** 풀렸다가 다시 생긴 원인은 새 알림이어야 하므로 시작 시각까지 넣어 구분 */
	private static OperatorAlertRequest couponIssuanceStopped(OperatorAlertSummaryCode summaryCode,
		String campaign, Instant startedAt) {
		Objects.requireNonNull(startedAt, "startedAt must not be null");
		String cause = OperatorAlertKind.COUPON_ISSUANCE_STOPPED + ":" + summaryCode + campaign;
		return new OperatorAlertRequest(
			OperatorAlertKind.COUPON_ISSUANCE_STOPPED,
			deterministicUid(cause),
			summaryCode,
			OperatorAlertSourcePosition.none(),
			deterministicUid(cause + ":" + startedAt));
	}

	private static OperatorAlertRequest quarantined(
		OperatorAlertKind kind,
		UUID decodedSubjectUid,
		OperatorAlertSummaryCode summaryCode,
		OperatorAlertSourcePosition sourcePosition) {
		Objects.requireNonNull(sourcePosition, "sourcePosition must not be null");
		if (!sourcePosition.present()) {
			throw new IllegalArgumentException("quarantine source position must be present");
		}
		UUID coordinateUid = deterministicUid(
			kind + ":" + sourcePosition.topic() + ":"
				+ sourcePosition.partition() + ":" + sourcePosition.offset());
		return new OperatorAlertRequest(
			kind,
			decodedSubjectUid != null ? decodedSubjectUid : coordinateUid,
			summaryCode,
			sourcePosition,
			coordinateUid);
	}

	private static OperatorAlertRequest paymentManualResolution(
		UUID operationUid,
		long dispatchGeneration,
		OperatorAlertSummaryCode summaryCode) {
		Objects.requireNonNull(operationUid, "operationUid must not be null");
		if (dispatchGeneration <= 0) {
			throw new IllegalArgumentException("dispatchGeneration must be positive");
		}
		return new OperatorAlertRequest(
			OperatorAlertKind.PAYMENT_MANUAL_RESOLUTION,
			operationUid,
			summaryCode,
			OperatorAlertSourcePosition.none(),
			deterministicUid(
				"PAYMENT_MANUAL_RESOLUTION:" + operationUid + ":"
					+ dispatchGeneration + ":" + summaryCode));
	}

	private static UUID deterministicUid(String identity) {
		return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
	}
}
