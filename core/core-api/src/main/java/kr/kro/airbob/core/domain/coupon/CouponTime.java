package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

/**
 * 서버 시간대에 기대지 않고 API의 Instant와 UTC DATETIME(6) 값을 서로 변환
 * 이벤트 날짜를 정하는 한국 시각도 UTC 값에서 계산
 */
public final class CouponTime {

	/** MySQL DATE에 저장할 수 있는 첫 날짜 */
	public static final LocalDate MIN_DATABASE_DATE = LocalDate.of(1000, 1, 1);
	/** MySQL DATE에 저장할 수 있는 마지막 날짜 */
	public static final LocalDate MAX_DATABASE_DATE = LocalDate.of(9999, 12, 31);

	private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
	private static final Instant MIN_DATABASE_INSTANT = Instant.parse("1000-01-01T00:00:00Z");
	private static final Instant MAX_DATABASE_INSTANT_EXCLUSIVE = Instant.parse("+10000-01-01T00:00:00Z");

	private CouponTime() {}

	public static LocalDateTime toUtc(Instant value) {
		if (value == null)
			return null;
		if (value.isBefore(MIN_DATABASE_INSTANT) || !value.isBefore(MAX_DATABASE_INSTANT_EXCLUSIVE)) {
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		}
		// 기간이나 이미 저장된 정책과 비교하기 전에 DATETIME(6)의 반올림에 맞춤
		Instant rounded = value.plusNanos(500).truncatedTo(ChronoUnit.MICROS);
		if (!rounded.isBefore(MAX_DATABASE_INSTANT_EXCLUSIVE)) {
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		}
		return LocalDateTime.ofInstant(rounded, ZoneOffset.UTC);
	}

	public static Instant toInstant(LocalDateTime utc) {
		return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
	}

	public static LocalDateTime toKoreanTime(LocalDateTime utc) {
		return LocalDateTime.ofInstant(utc.toInstant(ZoneOffset.UTC), KOREA);
	}

	public static Instant fromKoreanTime(LocalDateTime koreanTime) {
		return koreanTime.atZone(KOREA).toInstant();
	}
}
