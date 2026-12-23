package kr.kro.airbob.core.domain.coupon;

import java.sql.Connection;
import java.sql.SQLException;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 재건을 한 번에 하나만 하게 하는 MySQL 이름 잠금
 * 연결이 끊기면 풀리므로 재건하던 앱이 죽어도 남지 않음
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CouponRebuildLock {

	private static final String LOCK_NAME = "airbob:coupon-issuance-rebuild";

	private final JdbcTemplate jdbcTemplate;

	/**
	 * 잠금을 얻으면 실행, 다른 재건이 쥐고 있으면 기다리지 않고 false
	 * 잠금은 연결에 묶이므로 실행하는 동안 커넥션 하나를 따로 쥠
	 */
	public boolean runExclusively(Runnable action) {
		return jdbcTemplate.execute((ConnectionCallback<Boolean>)connection -> {
			JdbcTemplate lockSession = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
			Integer acquired = lockSession.queryForObject("SELECT GET_LOCK(?, 0)", Integer.class, LOCK_NAME);
			if (acquired == null || acquired != 1) {
				return false;
			}
			try {
				action.run();
			} finally {
				release(lockSession, connection);
			}
			return true;
		});
	}

	// 풀지 못한 연결을 풀에 돌려주면 그 연결이 닫힐 때까지 다음 재건이 거절됨
	private static void release(JdbcTemplate lockSession, Connection connection) throws SQLException {
		try {
			lockSession.queryForObject("SELECT RELEASE_LOCK(?)", Integer.class, LOCK_NAME);
		} catch (DataAccessException failure) {
			log.warn("Coupon rebuild lock was not released. The connection is closed instead. failure={}",
				failure.getClass().getName());
			connection.abort(Runnable::run);
		}
	}
}
