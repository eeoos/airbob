package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.Ticker;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.coupon.CouponTime;

/**
 * 이벤트 상세가 읽은 데이터를 담는 로컬 캐시(Caffeine), DB 시각을 받은 때부터 1초 만료이고 조회로 늘어나지 않음
 * 다 읽은 때부터 세면 읽는 도중에 관리자가 바꾼 내용이 1초보다 늦게 보임
 * 읽기 전용 새 트랜잭션으로 읽어, 트랜잭션 안에서 부르더라도 커밋되지 않은 값이 담기지 않음
 * 이벤트가 없거나 꺼졌다는 결과도 빈 값으로 담음
 * 관리자 변경으로 비우지 않음, 비워도 요청을 받은 서버뿐이고 1초 뒤에는 어느 서버나 새로 읽음
 */
@Component
public class PromotionDetailCache {

	private static final Duration TTL = Duration.ofSeconds(1);

	private final PromotionReader promotionReader;
	private final CouponReader couponReader;
	private final TransactionOperations readTransaction;
	private final Ticker ticker;
	private final AsyncCache<Long, Reading> cache;

	@Autowired
	public PromotionDetailCache(PromotionReader promotionReader, CouponReader couponReader,
		PlatformTransactionManager transactionManager) {
		this(promotionReader, couponReader, transactionManager, Ticker.systemTicker());
	}

	PromotionDetailCache(PromotionReader promotionReader, CouponReader couponReader,
		PlatformTransactionManager transactionManager, Ticker ticker) {
		this.promotionReader = promotionReader;
		this.couponReader = couponReader;
		this.readTransaction = readTransaction(transactionManager);
		this.ticker = ticker;
		this.cache = Caffeine.newBuilder()
			.maximumSize(100)
			.expireAfter(Expiry.creating(
				(Long promotionId, Reading reading) -> TTL.minusNanos(ticker.read() - reading.readTick())))
			.ticker(ticker)
			.buildAsync();
	}

	private static TransactionOperations readTransaction(PlatformTransactionManager transactionManager) {
		TransactionTemplate template = new TransactionTemplate(transactionManager);
		template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		template.setReadOnly(true);
		return template;
	}

	/** 켜진 이벤트의 지금 상세, 없거나 꺼진 이벤트면 빈 값 */
	Optional<PublicPromotionDetail> find(Long promotionId) {
		return getOrRead(promotionId).snapshot().map(snapshot -> snapshot.toDetail(ticker.read()));
	}

	/**
	 * 캐시에 없으면 처음 온 요청이 자기 스레드에서 읽고, 함께 온 요청은 그 결과나 실패를 같이 받음
	 * LoadingCache로 두면 읽기가 실패했을 때 기다리던 요청이 하나씩 차례로 다시 읽어, MySQL이 멈춘 동안 요청 수만큼 늦어짐
	 * 실패한 읽기는 담지 않으므로 다음 요청은 새로 읽음
	 */
	private Reading getOrRead(Long promotionId) {
		CompletableFuture<Reading> mine = new CompletableFuture<>();
		CompletableFuture<Reading> shared = cache.get(promotionId, (key, executor) -> mine);
		if (shared == mine) {
			try {
				mine.complete(readTransaction.execute(status -> read(promotionId)));
			} catch (Throwable failure) {
				// Caffeine은 기다리던 요청을 깨운 뒤에 지우므로, 그 틈에 온 요청이 이 실패를 다시 받지 않도록 먼저 지움
				cache.asMap().remove(promotionId, mine);
				// 끝내지 않으면 기다리는 요청이 계속 멈춰 있으므로 Error도 전달
				mine.completeExceptionally(failure);
				throw failure;
			}
		}
		try {
			return shared.join();
		} catch (CompletionException exception) {
			// 처음 읽은 요청과 같은 응답이 되도록 감싼 예외를 풂
			if (exception.getCause() instanceof RuntimeException failure) {
				throw failure;
			}
			throw exception;
		}
	}

	private Reading read(Long promotionId) {
		LocalDateTime readAt = couponReader.readDatabaseNow();
		// DB 시각을 받은 뒤에 재야 계산한 시각이 DB보다 앞서지 않음, 앞서면 시작 전인 회차가 OPEN으로 보임
		long readTick = ticker.read();
		Optional<PromotionDetailSnapshot> snapshot = promotionReader.findActive(promotionId).map(promotion -> {
			LocalDate today = CouponTime.toKoreanTime(readAt).toLocalDate();
			List<Coupon> coupons = couponReader.readPromotionCouponsFrom(promotionId, today);
			Map<Long, Integer> savedCounts = couponReader.countSavedByCouponId(
				coupons.stream().map(Coupon::getId).toList());
			return new PromotionDetailSnapshot(promotion, coupons, savedCounts, readAt, readTick);
		});
		return new Reading(snapshot, readTick);
	}

	/**
	 * 한 번 읽은 결과
	 * @param snapshot 없거나 꺼진 이벤트면 빈 값
	 * @param readTick DB 시각을 받은 직후의 단조 시계 값, 만료의 기준
	 */
	private record Reading(Optional<PromotionDetailSnapshot> snapshot, long readTick) {
	}
}
