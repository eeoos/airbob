package kr.kro.airbob.testsupport;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import com.github.benmanes.caffeine.cache.Ticker;

/** 테스트가 넘길 때만 흐르는 캐시의 단조 시계 */
public final class ManualTicker implements Ticker {

	private final AtomicLong nanos = new AtomicLong();

	@Override
	public long read() {
		return nanos.get();
	}

	public void advance(Duration duration) {
		nanos.addAndGet(duration.toNanos());
	}
}
