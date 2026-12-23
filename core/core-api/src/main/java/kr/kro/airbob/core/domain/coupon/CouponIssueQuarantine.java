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

	@Column(nullable = false)
	private Instant quarantinedAt;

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

	/** 저장도 취소도 정해지지 않아 회원 기록과 번호를 차지하는 발급인지 */
	public boolean isUnsettled() {
		return status == CouponIssueQuarantineStatus.QUARANTINED || isAwaitingSave();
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
