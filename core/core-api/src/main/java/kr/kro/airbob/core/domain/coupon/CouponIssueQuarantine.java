package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 저장할 수 없어 격리한 발급, 다시 격리돼도 같은 행을 씀
 * 없는 회원이나 캠페인의 발급도 담으므로 연관 관계 없이 ID만 가짐
 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "coupon_issue_quarantine", uniqueConstraints = @UniqueConstraint(name = "uk_coupon_issue_quarantine_issue", columnNames = {
	"member_id", "coupon_id", "issued_at"}))
public class CouponIssueQuarantine {

	public static final int CANCEL_REASON_MAX_LENGTH = 200;

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false)
	private Long couponId;

	@Column(nullable = false)
	private Long memberId;

	@Column(nullable = false)
	private Integer issueNumber;

	@Column(nullable = false)
	private Instant issuedAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 30)
	private CouponIssueQuarantineCause cause;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 30)
	private CouponIssueQuarantineStatus status;

	@Column(length = CANCEL_REASON_MAX_LENGTH)
	private String cancelReason;

	@Column(nullable = false)
	private Instant quarantinedAt;

	private Instant nextPublishAt;

	public static CouponIssueQuarantine of(CouponIssueId issueId, CouponIssueQuarantineCause cause,
		Instant quarantinedAt) {
		CouponIssueQuarantine quarantine = new CouponIssueQuarantine();
		quarantine.couponId = issueId.couponId();
		quarantine.memberId = issueId.memberId();
		quarantine.issueNumber = issueId.issueNumber();
		quarantine.issuedAt = issueId.issuedAt();
		quarantine.quarantine(cause, quarantinedAt);
		return quarantine;
	}

	public CouponIssueId toIssueId() {
		return new CouponIssueId(couponId, memberId, issueNumber, issuedAt);
	}

	/**
	 * 저장을 기다리는 상태가 아니면 뒤늦게 온 메시지로 저장하지 않음
	 * 취소한 발급을 저장하면 돌려준 번호까지 합쳐 총수량을 넘음
	 */
	public boolean isAwaitingSave() {
		return status == CouponIssueQuarantineStatus.RETRYING;
	}

	/** 저장을 기다리지도 않고 저장되지도 않아, 저장 대기에 있으면 안 되는 발급인지 */
	public boolean isExcludedFromSaving() {
		return !isAwaitingSave() && status != CouponIssueQuarantineStatus.SAVED;
	}

	/** 저장도 취소도 정해지지 않아 회원 기록과 번호를 차지하는 발급인지 */
	public boolean isUnsettled() {
		return status == CouponIssueQuarantineStatus.QUARANTINED || isAwaitingSave();
	}

	/**
	 * 격리를 풀고 저장을 다시 기다림
	 * @throws CoreException 지금 격리된 발급이 아니면 COUPON_ISSUE_NOT_QUARANTINED
	 */
	public void retry(Instant publishAt) {
		requireQuarantined();
		status = CouponIssueQuarantineStatus.RETRYING;
		nextPublishAt = publishAt;
	}

	public boolean isPublishDue(Instant now) {
		return isAwaitingSave() && !nextPublishAt.isAfter(now);
	}

	public void postponePublish(Instant publishAt) {
		nextPublishAt = publishAt;
	}

	/**
	 * 취소하기로 정함, 이때부터 다시 저장할 수 없고 재고는 finishCanceling 전에 돌아옴
	 * @throws CoreException 지금 격리된 발급이 아니면 COUPON_ISSUE_NOT_QUARANTINED
	 */
	public void startCanceling(String reason) {
		requireQuarantined();
		status = CouponIssueQuarantineStatus.CANCELING;
		cancelReason = reason;
	}

	public boolean isCanceling() {
		return status == CouponIssueQuarantineStatus.CANCELING;
	}

	public void finishCanceling() {
		status = CouponIssueQuarantineStatus.CANCELED;
	}

	private void requireQuarantined() {
		if (status != CouponIssueQuarantineStatus.QUARANTINED) {
			throw new CoreException(ErrorType.COUPON_ISSUE_NOT_QUARANTINED);
		}
	}

	/**
	 * 다시 저장하다 또 실패한 발급을 같은 행으로 다시 격리
	 * @return 다시 격리했는지, 저장을 기다리던 기록이 아니면 바꾸지 않고 false
	 */
	public boolean quarantineAgain(CouponIssueQuarantineCause newCause, Instant newQuarantinedAt) {
		if (!isAwaitingSave()) {
			return false;
		}
		quarantine(newCause, newQuarantinedAt);
		return true;
	}

	private void quarantine(CouponIssueQuarantineCause newCause, Instant newQuarantinedAt) {
		cause = newCause;
		status = CouponIssueQuarantineStatus.QUARANTINED;
		quarantinedAt = newQuarantinedAt;
	}

	/** 저장을 기다리던 기록만 저장됨으로 변경 */
	public void markSaved() {
		if (isAwaitingSave()) {
			status = CouponIssueQuarantineStatus.SAVED;
		}
	}
}
