package kr.kro.airbob.testsupport;

import java.sql.Statement;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/** 쿠폰 행을 직접 넣는 테스트에서 그 쿠폰이 속할 이벤트 */
public final class PromotionFixture {

	private PromotionFixture() {}

	/**
	 * 켜진 상시 이벤트를 넣고 그 ID를 반환
	 * 쿠폰마다 새로 넣으면 이벤트 날짜가 같아도 (promotion_id, event_date) 유일 키와 부딪히지 않음
	 */
	public static long insert(JdbcTemplate jdbc) {
		KeyHolder key = new GeneratedKeyHolder();
		jdbc.update(connection -> connection.prepareStatement("""
			INSERT INTO promotion (name, coupon_name, image_url, start_date, end_date, is_active, display_order,
			discount_type, discount_value, total_quantity, issue_start_time, issue_end_time, usable_days,
			created_at, updated_at)
			VALUES ('이벤트', '쿠폰', 'https://image.test.invalid/promotion.png', '2000-01-01', '9999-12-31', true, 1,
			'FIXED_AMOUNT', 1000, 100, '12:00:00', '23:59:59', 1, NOW(6), NOW(6))
			""", Statement.RETURN_GENERATED_KEYS), key);
		return key.getKey().longValue();
	}
}
