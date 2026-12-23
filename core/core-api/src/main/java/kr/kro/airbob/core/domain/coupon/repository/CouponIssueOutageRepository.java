package kr.kro.airbob.core.domain.coupon.repository;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

/**
 * 쿠폰 전용 Redis 연결 장애의 기록, 이어지는 동안 한 행만 있음
 */
@Repository
@RequiredArgsConstructor
public class CouponIssueOutageRepository {

	private final JdbcTemplate jdbcTemplate;

	/** @return 새로 기록했는지, 이미 기록된 장애면 아무것도 바꾸지 않고 false */
	public boolean insertIfAbsent(Instant startedAt) {
		return jdbcTemplate.update("INSERT IGNORE INTO coupon_issue_outage (id, started_at) VALUES (1, ?)",
			new SqlParameterValue(Types.TIMESTAMP, LocalDateTime.ofInstant(startedAt, ZoneOffset.UTC))) == 1;
	}

	public void delete() {
		jdbcTemplate.update("DELETE FROM coupon_issue_outage WHERE id = 1");
	}
}
