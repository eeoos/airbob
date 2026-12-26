package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.PromotionFixture;

/**
 * 예약 취소 시 쿠폰 복원, 취소 보상(취소 실패) 시 재사용 라운드트립 검증.
 */
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@MockElasticsearchAndS3
class CouponRestoreTest extends ContainerContextTest {

	private static final long RESERVATION_ID = 100L;

	@Autowired
	private CouponUsageManager couponUsageManager;
	@Autowired
	private CouponRepository couponRepository;
	@Autowired
	private MemberCouponRepository memberCouponRepository;
	@Autowired
	private MemberRepository memberRepository;
	@Autowired
	private JdbcTemplate jdbc;

	private Member member;
	private Coupon coupon;

	@BeforeEach
	void setUp() {
		memberCouponRepository.deleteAllInBatch();
		couponRepository.deleteAllInBatch();
		memberRepository.deleteAllInBatch();

		member = memberRepository
			.save(Member.builder().email("u@test.com").nickname("u").password("synthetic-password-hash").build());
		coupon = couponRepository.save(Coupon.builder()
			.promotionId(PromotionFixture.insert(jdbc))
			.eventDate(LocalDate.of(2025, 1, 1))
			.name("10% 할인")
			.discountType(DiscountType.PERCENTAGE)
			.discountValue(10)
			.issueStartAt(LocalDateTime.now().minusDays(1))
			.issueEndAt(LocalDateTime.now().plusDays(7))
			.usableFrom(LocalDateTime.now().minusDays(1))
			.usableUntil(LocalDateTime.now().plusDays(7))
			.isActive(true)
			.build());
		memberCouponRepository.save(MemberCouponFixture.issued(member, coupon));
	}

	@Test
	@DisplayName("사용 → 취소 복원 → 취소 보상 재사용 라운드트립")
	void useRestoreReuse() {
		long discount = couponUsageManager.use(member.getId(), coupon.getId(), RESERVATION_ID, 100_000L);
		assertThat(discount).isEqualTo(10_000L);
		assertThat(usedFlag()).as("사용 후 used=true").isTrue();

		couponUsageManager.restore(RESERVATION_ID);
		assertThat(usedFlag()).as("취소 복원 후 used=false").isFalse();

		couponUsageManager.reuse(RESERVATION_ID);
		assertThat(usedFlag()).as("취소 보상 재사용 후 used=true").isTrue();
	}

	@Test
	@DisplayName("복원은 멱등하다 — 사용되지 않은 쿠폰에 복원해도 안전")
	void restoreIsIdempotent() {
		// 사용하지 않은 상태에서 복원 호출 → 변화 없음
		couponUsageManager.restore(RESERVATION_ID);
		assertThat(usedFlag()).isFalse();
	}

	private boolean usedFlag() {
		MemberCoupon mc = memberCouponRepository.findByMemberIdAndCouponId(member.getId(), coupon.getId())
			.orElseThrow();
		return mc.isUsed();
	}
}
