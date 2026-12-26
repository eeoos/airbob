package kr.kro.airbob.core.domain.operatoralert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.core.domain.accommodation.cache.messaging.event.AccommodationDetailCacheInvalidationRequestedV1;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertKind;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSummaryCode;

class OperatorAlertRequestTest {

	private static final UUID OPERATION_UID = UUID.fromString("53f2e8da-eb31-40f3-a768-6827048c347c");
	private static final UUID ACCOMMODATION_UID = UUID.fromString("46b24f9f-5d74-4ca2-af06-e1f49766276a");

	@Test
	void manualReviewOccurrenceIsStablePerOperationAndReviewCycle() {
		OperatorAlertRequest first = OperatorAlertRequest.paymentManualReview(OPERATION_UID, 1);
		OperatorAlertRequest duplicate = OperatorAlertRequest.paymentManualReview(OPERATION_UID, 1);
		OperatorAlertRequest nextCycle = OperatorAlertRequest.paymentManualReview(OPERATION_UID, 2);

		assertThat(first)
			.isEqualTo(duplicate)
			.extracting(
				OperatorAlertRequest::kind,
				OperatorAlertRequest::subjectUid,
				OperatorAlertRequest::summaryCode,
				OperatorAlertRequest::sourcePosition)
			.containsExactly(
				OperatorAlertKind.PAYMENT_MANUAL_REVIEW,
				OPERATION_UID,
				OperatorAlertSummaryCode.PROVIDER_RESULT_UNKNOWN,
				OperatorAlertSourcePosition.none());
		assertThat(nextCycle.occurrenceUid()).isNotEqualTo(first.occurrenceUid());
	}

	@Test
	void quarantineOccurrenceIsTheCanonicalCoordinateAndPoisonSubjectIsDeterministic() {
		OperatorAlertSourcePosition source = new OperatorAlertSourcePosition("PAYMENT_OPERATION.events", 2, 41L);

		OperatorAlertRequest valid = OperatorAlertRequest.paymentOperationQuarantined(OPERATION_UID, source);
		OperatorAlertRequest poison = OperatorAlertRequest.paymentOperationQuarantined(null, source);
		OperatorAlertRequest poisonDuplicate = OperatorAlertRequest.paymentOperationQuarantined(null, source);

		assertThat(valid.kind()).isEqualTo(OperatorAlertKind.PAYMENT_OPERATION_QUARANTINED);
		assertThat(valid.subjectUid()).isEqualTo(OPERATION_UID);
		assertThat(valid.summaryCode()).isEqualTo(OperatorAlertSummaryCode.MESSAGE_PROCESSING_FAILED);
		assertThat(valid.sourcePosition()).isEqualTo(source);
		assertThat(poison).isEqualTo(poisonDuplicate);
		assertThat(poison.subjectUid()).isEqualTo(poison.occurrenceUid());
		assertThat(poison.occurrenceUid()).isEqualTo(valid.occurrenceUid());
	}

	@Test
	void searchQuarantineUsesTheAccommodationWhenThePayloadIsValid() {
		OperatorAlertSourcePosition source = new OperatorAlertSourcePosition("ACCOMMODATION_INDEX.events", 0, 7L);

		OperatorAlertRequest request = OperatorAlertRequest.accommodationIndexQuarantined(ACCOMMODATION_UID, source);

		assertThat(request.kind()).isEqualTo(OperatorAlertKind.ACCOMMODATION_INDEX_QUARANTINED);
		assertThat(request.subjectUid()).isEqualTo(ACCOMMODATION_UID);
		assertThat(request.summaryCode()).isEqualTo(OperatorAlertSummaryCode.INDEX_REFRESH_FAILED);
		assertThat(request.sourcePosition()).isEqualTo(source);
	}

	@Test
	void cacheQuarantineUsesSafeCoordinateIdentityAndDedicatedSummary() {
		OperatorAlertSourcePosition source = OperatorAlertSourcePosition.from(
			AccommodationDetailCacheInvalidationRequestedV1.DESCRIPTOR,
			AccommodationDetailCacheInvalidationRequestedV1.TOPIC,
			2,
			19L);

		OperatorAlertRequest request = OperatorAlertRequest.accommodationCacheQuarantined(source);

		assertThat(request.kind()).isEqualTo(OperatorAlertKind.ACCOMMODATION_CACHE_QUARANTINED);
		assertThat(request.summaryCode()).isEqualTo(OperatorAlertSummaryCode.CACHE_INVALIDATION_FAILED);
		assertThat(request.subjectUid()).isEqualTo(request.occurrenceUid());
		assertThat(request.sourcePosition()).isEqualTo(source);
	}

	@Test
	@DisplayName("쿠폰 발급 격리 알림은 어느 발급인지 싣지 않고 출처 좌표와 격리한 시각으로 구분한다")
	void identifiesCouponIssueQuarantineByCoordinateAndTime() {
		OperatorAlertSourcePosition source = OperatorAlertSourcePosition.from(
			CouponIssueConfirmedV1.DESCRIPTOR, CouponIssueConfirmedV1.TOPIC, 1, 23L);

		Instant quarantinedAt = Instant.parse("2026-12-23T01:00:00Z");

		OperatorAlertRequest request = OperatorAlertRequest.couponIssueQuarantined(source, quarantinedAt);
		OperatorAlertRequest quarantinedAgain = OperatorAlertRequest.couponIssueQuarantined(source,
			quarantinedAt.plusSeconds(1));
		OperatorAlertRequest unidentified = OperatorAlertRequest.couponIssueUnidentified(source);

		assertThat(request.kind()).isEqualTo(OperatorAlertKind.COUPON_ISSUE_QUARANTINED);
		assertThat(request.summaryCode()).isEqualTo(OperatorAlertSummaryCode.COUPON_ISSUE_SAVE_FAILED);
		assertThat(request.sourcePosition()).isEqualTo(source);
		assertThat(request).isEqualTo(OperatorAlertRequest.couponIssueQuarantined(source, quarantinedAt));
		assertThat(quarantinedAgain.subjectUid()).isEqualTo(request.subjectUid());
		assertThat(quarantinedAgain.occurrenceUid()).isNotEqualTo(request.occurrenceUid());
		assertThat(unidentified).isEqualTo(OperatorAlertRequest.couponIssueUnidentified(source));
	}

	@Test
	@DisplayName("쿠폰 발급 중단 알림은 원인마다 요약 코드가 다르고 시작 시각이 다르면 새 알림이다")
	void identifiesCouponIssuanceStopByCauseAndStartTime() {
		Instant startedAt = Instant.parse("2026-12-23T01:00:00Z");
		List<OperatorAlertRequest> causes = List.of(
			OperatorAlertRequest.couponIssueSaveDelayed(startedAt),
			OperatorAlertRequest.couponIssueRecordsLost(startedAt),
			OperatorAlertRequest.couponCampaignRecordsMissing(1, startedAt),
			OperatorAlertRequest.couponCampaignRecordsMissing(2, startedAt),
			OperatorAlertRequest.couponIssueStoreUnavailable(startedAt));
		OperatorAlertRequest delayedAgain = OperatorAlertRequest.couponIssueSaveDelayed(startedAt.plusNanos(1_000));

		assertThat(causes).extracting(OperatorAlertRequest::kind)
			.containsOnly(OperatorAlertKind.COUPON_ISSUANCE_STOPPED);
		assertThat(causes).extracting(OperatorAlertRequest::summaryCode).containsExactly(
			OperatorAlertSummaryCode.COUPON_ISSUE_SAVE_DELAYED,
			OperatorAlertSummaryCode.COUPON_ISSUE_RECORDS_LOST,
			OperatorAlertSummaryCode.COUPON_CAMPAIGN_RECORDS_MISSING,
			OperatorAlertSummaryCode.COUPON_CAMPAIGN_RECORDS_MISSING,
			OperatorAlertSummaryCode.COUPON_ISSUE_STORE_UNAVAILABLE);
		assertThat(causes).extracting(OperatorAlertRequest::subjectUid).doesNotHaveDuplicates();
		assertThat(causes).extracting(OperatorAlertRequest::occurrenceUid).doesNotHaveDuplicates();
		assertThat(causes.getFirst()).isEqualTo(OperatorAlertRequest.couponIssueSaveDelayed(startedAt));
		assertThat(delayedAgain.subjectUid()).isEqualTo(causes.getFirst().subjectUid());
		assertThat(delayedAgain.occurrenceUid()).isNotEqualTo(causes.getFirst().occurrenceUid());
	}

	@Test
	@DisplayName("회차 준비 실패 알림은 이벤트 ID와 날짜를 담고, 둘이 모두 같을 때만 같은 알림이다")
	void identifiesDailyCouponNotPreparedByPromotionAndEventDate() {
		LocalDate eventDate = LocalDate.of(2026, 12, 28);

		OperatorAlertRequest request = OperatorAlertRequest.dailyCouponNotPrepared(7L, eventDate);
		OperatorAlertRequest nextDay = OperatorAlertRequest.dailyCouponNotPrepared(7L, eventDate.plusDays(1));
		OperatorAlertRequest otherPromotion = OperatorAlertRequest.dailyCouponNotPrepared(8L, eventDate);

		assertThat(request.kind()).isEqualTo(OperatorAlertKind.DAILY_COUPON_NOT_PREPARED);
		assertThat(request.summaryCode()).isEqualTo(OperatorAlertSummaryCode.DAILY_COUPON_NOT_PREPARED);
		assertThat(request.sourcePosition()).isEqualTo(OperatorAlertSourcePosition.none());
		assertThat(request.promotionId()).isEqualTo(7L);
		assertThat(request.eventDate()).isEqualTo(eventDate);
		assertThat(request).isEqualTo(OperatorAlertRequest.dailyCouponNotPrepared(7L, eventDate));
		assertThat(List.of(nextDay, otherPromotion)).allSatisfy(other -> {
			assertThat(other.subjectUid()).isNotEqualTo(request.subjectUid());
			assertThat(other.occurrenceUid()).isNotEqualTo(request.occurrenceUid());
		});
	}

	@Test
	void manualResolutionAlertsAreIdentifierOnlyAndStablePerGenerationAndAction() {
		OperatorAlertRequest requested = OperatorAlertRequest.paymentReconciliationRequested(OPERATION_UID, 7);
		OperatorAlertRequest duplicate = OperatorAlertRequest.paymentReconciliationRequested(OPERATION_UID, 7);
		OperatorAlertRequest nextGeneration = OperatorAlertRequest.paymentReconciliationRequested(OPERATION_UID, 8);
		OperatorAlertRequest applied = OperatorAlertRequest.paymentReconciliationApplied(OPERATION_UID, 7);

		assertThat(requested).isEqualTo(duplicate);
		assertThat(requested.kind()).isEqualTo(OperatorAlertKind.PAYMENT_MANUAL_RESOLUTION);
		assertThat(requested.summaryCode())
			.isEqualTo(OperatorAlertSummaryCode.RECONCILIATION_REQUESTED);
		assertThat(requested.sourcePosition()).isEqualTo(OperatorAlertSourcePosition.none());
		assertThat(nextGeneration.occurrenceUid()).isNotEqualTo(requested.occurrenceUid());
		assertThat(applied.occurrenceUid()).isNotEqualTo(requested.occurrenceUid());
	}

	@Test
	@DisplayName("수동 검토 횟수와 배차 세대는 1부터 받고 0은 거절한다")
	void acceptsFirstReviewCycleAndGenerationButRejectsZero() {
		assertThat(OperatorAlertRequest.paymentManualReview(OPERATION_UID, 1).subjectUid())
			.isEqualTo(OPERATION_UID);
		assertThat(OperatorAlertRequest.paymentReconciliationRequested(OPERATION_UID, 1).subjectUid())
			.isEqualTo(OPERATION_UID);
		assertThatThrownBy(() -> OperatorAlertRequest.paymentManualReview(OPERATION_UID, 0))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> OperatorAlertRequest.paymentReconciliationRequested(OPERATION_UID, 0))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	@DisplayName("수동 해결 조치는 조치마다 다른 요약 코드로 알린다")
	void usesOwnSummaryCodeForEachManualResolutionAction() {
		assertThat(List.of(
			OperatorAlertRequest.paymentReconciliationRequested(OPERATION_UID, 7),
			OperatorAlertRequest.paymentReconciliationApplied(OPERATION_UID, 7),
			OperatorAlertRequest.paymentReconciliationDeclined(OPERATION_UID, 7),
			OperatorAlertRequest.paymentReconciliationReturnedToReview(OPERATION_UID, 7),
			OperatorAlertRequest.paymentMarkedNotPaid(OPERATION_UID, 7)))
			.extracting(OperatorAlertRequest::summaryCode)
			.containsExactly(
				OperatorAlertSummaryCode.RECONCILIATION_REQUESTED,
				OperatorAlertSummaryCode.RECONCILIATION_APPLIED,
				OperatorAlertSummaryCode.RECONCILIATION_DECLINED,
				OperatorAlertSummaryCode.RECONCILIATION_RETURNED_TO_REVIEW,
				OperatorAlertSummaryCode.PAYMENT_MARKED_NOT_PAID);
	}
}
