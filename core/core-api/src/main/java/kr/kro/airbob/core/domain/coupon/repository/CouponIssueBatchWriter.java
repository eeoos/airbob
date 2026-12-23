package kr.kro.airbob.core.domain.coupon.repository;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import lombok.RequiredArgsConstructor;

/**
 * 확정된 발급 묶음을 여러 행 문장 하나로 쓰는 저장소
 * 보유 쿠폰은 기본 키를 DB가 매겨 JPA로는 한 건마다 INSERT가 나감
 */
@Repository
@RequiredArgsConstructor
public class CouponIssueBatchWriter {

	private final JdbcTemplate jdbcTemplate;

	public void insertAll(List<CouponIssueId> issueIds, Instant savedAt) {
		List<Object> arguments = new ArrayList<>(issueIds.size() * 6);
		for (CouponIssueId issueId : issueIds) {
			arguments.add(issueId.memberId());
			arguments.add(issueId.couponId());
			arguments.add(issueId.issueNumber());
			arguments.add(toUtcDateTime(issueId.issuedAt()));
			arguments.add(toUtcDateTime(savedAt));
			arguments.add(toUtcDateTime(savedAt));
		}
		jdbcTemplate.update("""
			INSERT INTO member_coupon (member_id, coupon_id, issue_number, issued_at, used, created_at, updated_at)
			VALUES\s""" + repeat("(?, ?, ?, ?, FALSE, ?, ?)", issueIds.size()), arguments.toArray());
	}

	/**
	 * 캠페인별 저장 수 증가
	 * 여러 소비자가 서로 기다리다 교착되지 않도록 캠페인 ID 순서로 잠금
	 */
	public void increaseSavedCounts(SortedMap<Long, Integer> increases) {
		List<Object> arguments = new ArrayList<>(increases.size() * 2);
		increases.forEach((couponId, increase) -> {
			arguments.add(couponId);
			arguments.add(increase);
		});
		jdbcTemplate.update("INSERT INTO coupon_saved_count (coupon_id, saved_count) VALUES "
			+ repeat("(?, ?)", increases.size())
			+ " AS incoming ON DUPLICATE KEY UPDATE saved_count = coupon_saved_count.saved_count + incoming.saved_count",
			arguments.toArray());
	}

	private static String repeat(String values, int count) {
		return String.join(", ", Collections.nCopies(count, values));
	}

	private static SqlParameterValue toUtcDateTime(Instant value) {
		return new SqlParameterValue(Types.TIMESTAMP, LocalDateTime.ofInstant(value, ZoneOffset.UTC));
	}
}
