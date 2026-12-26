package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.given;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.api.controller.v1.coupon.response.CouponResponseDto;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.support.cursor.dto.CursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest.CursorPageRequest;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse.PageInfo;
import kr.kro.airbob.core.support.cursor.util.CursorDecoder;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import kr.kro.airbob.testsupport.PromotionFixture;
import tools.jackson.databind.ObjectMapper;

@ContainerDataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@ActiveProfiles("test")
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class,
	CouponQueryService.class, CouponReader.class,
	CursorPageInfoCreator.class, CursorEncoder.class, CursorDecoder.class,
	MemberCouponReadIntegrationTest.ReadTestConfiguration.class})
@DisplayName("내 쿠폰 목록 MySQL 조회 계약")
class MemberCouponReadIntegrationTest {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 8, 3, 0); // 한국 시간 12시
	private static final long MEMBER_ID = 7L;

	@Autowired
	private CouponQueryService service;
	@Autowired
	private MemberCouponRepository memberCouponRepository;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private ObjectMapper objectMapper;
	@Autowired
	private CursorDecoder cursorDecoder;
	@Autowired
	private EntityManager entityManager;
	@Autowired
	private EntityManagerFactory entityManagerFactory;
	@Autowired
	private SqlCapture sqlCapture;
	@MockitoBean
	private CouponTimeProvider timeProvider;

	@BeforeEach
	void fixture() {
		given(timeProvider.now()).willReturn(NOW);
		jdbc.update(
			"""
				INSERT INTO member (id, nickname, status, updated_at, email, password, role, created_at)
				VALUES (7, 'owner', 'ACTIVE', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', 'MEMBER', NOW(6)), (8, 'other', 'ACTIVE', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', 'MEMBER', NOW(6))
				""");
	}

	@Test
	@DisplayName("공유 JSON의 네 상태와 매진·발급 종료 쿠폰을 한 번에 반환한다")
	void returnsSharedFrontendContractInOneQuery() throws Exception {
		String[] names = {"매진 쿠폰", "사용 예정 쿠폰", "사용 완료 쿠폰", "만료 쿠폰", "발급 종료 보유 쿠폰"};
		for (int index = 0; index < names.length; index++) {
			long couponId = 12L + index;
			insertCoupon(couponId, names[index], true,
				couponId == 12 ? NOW : couponId == 13 ? NOW.plusHours(1) : NOW.minusDays(1),
				couponId == 15 ? NOW : NOW.plusMonths(1));
			insertOwned(101L + index, MEMBER_ID, couponId, couponId == 14, NOW.minusMinutes(index));
		}
		jdbc.update("UPDATE coupon SET total_quantity = 2 WHERE id = 12");
		jdbc.update("UPDATE coupon SET issue_end_at = ? WHERE id = 16", NOW);
		insertOwned(201, 8L, 12, true, NOW.plusMinutes(1));
		Statistics statistics = prepareMeasurement();

		var result = CouponResponseDto.MemberCouponInfos.from(service.getMyCoupons(MEMBER_ID, firstPage(20), null));

		try (var fixture = new ClassPathResource("contracts/member-coupons.json").getInputStream()) {
			assertThat(objectMapper.readTree(objectMapper.writeValueAsString(result)))
				.isEqualTo(objectMapper.readTree(fixture));
		}
		assertRead(statistics);
	}

	// used, active, now, 상태, 명세의 표에서 옮긴 필터별 기대값(AVAILABLE, CURRENT, HISTORY에 나오는지)
	@ParameterizedTest
	@CsvSource({
		"false, true, 2026-09-08T02:59:59.999999, UPCOMING, false, true, false",
		"false, true, 2026-09-08T03:00:00, AVAILABLE, true, true, false",
		"false, true, 2026-09-08T03:59:59.999999, AVAILABLE, true, true, false",
		"false, true, 2026-09-08T04:00:00, EXPIRED, false, false, true",
		"false, false, 2026-09-08T04:00:00, EXPIRED, false, false, true",
		"false, false, 2026-09-08T02:59:59.999999, UPCOMING, false, true, false",
		"false, false, 2026-09-08T03:00:00, AVAILABLE, true, true, false",
		"true, false, 2026-09-08T04:00:00, USED, false, false, true",
		"true, false, 2026-09-08T02:59:59.999999, USED, false, false, true",
		"true, true, 2026-09-08T03:00:00, USED, false, false, true"
	})
	@DisplayName("상태는 사용 완료→만료→사용 예정 순서로 시작 포함·종료 제외 경계를 지키고, 캠페인의 활성 여부와 관계없이 그 상태가 속한 필터에만 나온다")
	void preservesStatusBoundariesAndPrecedence(boolean used, boolean active, LocalDateTime now,
		MemberCouponStatus expected, boolean inAvailable, boolean inCurrent, boolean inHistory) {
		insertCoupon(12, "기간 경계", active, NOW, NOW.plusHours(1));
		insertOwned(101, MEMBER_ID, 12, used, NOW.minusDays(1));
		given(timeProvider.now()).willReturn(now);

		assertThat(readStatuses(null)).containsExactly(expected);
		assertThat(readStatuses(MemberCouponFilterType.AVAILABLE))
			.isEqualTo(inAvailable ? List.of(expected) : List.of());
		assertThat(readStatuses(MemberCouponFilterType.CURRENT)).isEqualTo(inCurrent ? List.of(expected) : List.of());
		assertThat(readStatuses(MemberCouponFilterType.HISTORY)).isEqualTo(inHistory ? List.of(expected) : List.of());
	}

	@Test
	@DisplayName("네 상태를 보유한 회원에게 필터에 속한 상태의 본인 쿠폰만 최소 결제 금액과 관계없이 반환한다")
	void returnsOwnedCouponsOfEachFilter() {
		insertCoupon(12, "사용 완료", true, NOW.minusDays(1), NOW.plusDays(1));
		insertCoupon(13, "만료", true, NOW.minusDays(1), NOW);
		insertCoupon(14, "사용 예정", true, NOW.plusHours(1), NOW.plusDays(1));
		insertCoupon(15, "사용 가능", true, NOW.minusDays(1), NOW.plusDays(1));
		for (long couponId = 12; couponId <= 15; couponId++) {
			insertOwned(100 + couponId, MEMBER_ID, couponId, couponId == 12, NOW.minusMinutes(couponId));
			insertOwned(200 + couponId, 8L, couponId, couponId == 12, NOW.minusMinutes(couponId));
		}

		assertThat(read(MemberCouponFilterType.AVAILABLE, firstPage(20)).infos())
			.extracting(CouponResponseDto.MemberCouponInfo::couponId, CouponResponseDto.MemberCouponInfo::status,
				CouponResponseDto.MemberCouponInfo::minPaymentPrice)
			.containsExactly(tuple(15L, MemberCouponStatus.AVAILABLE, 50000));
		assertThat(read(MemberCouponFilterType.CURRENT, firstPage(20)).infos())
			.extracting(CouponResponseDto.MemberCouponInfo::couponId, CouponResponseDto.MemberCouponInfo::status)
			.containsExactly(tuple(14L, MemberCouponStatus.UPCOMING), tuple(15L, MemberCouponStatus.AVAILABLE));
		assertThat(read(MemberCouponFilterType.HISTORY, firstPage(20)).infos())
			.extracting(CouponResponseDto.MemberCouponInfo::couponId, CouponResponseDto.MemberCouponInfo::status)
			.containsExactly(tuple(12L, MemberCouponStatus.USED), tuple(13L, MemberCouponStatus.EXPIRED));
	}

	@Test
	@DisplayName("필터에 맞는 쿠폰이 없으면 다음 커서 없는 빈 목록을 반환한다")
	void returnsEmptyPageWhenNoCouponMatchesFilter() {
		insertCoupon(12, "만료", true, NOW.minusDays(1), NOW);
		insertOwned(101, MEMBER_ID, 12, false, NOW);

		var result = read(MemberCouponFilterType.CURRENT, firstPage(20));

		assertThat(result.infos()).isEmpty();
		assertThat(result.pageInfo()).isEqualTo(new PageInfo(false, null, 0));
	}

	@Test
	@DisplayName("최근에 저장된 쿠폰 20장이 모두 만료여도 먼저 저장된 쓸 수 있는 쿠폰이 CURRENT의 첫 페이지에 나온다")
	void findsCurrentCouponBehindFullPageOfExpiredCoupons() {
		insertCoupon(12, "사용 가능", true, NOW.minusDays(1), NOW.plusDays(1));
		insertOwned(100, MEMBER_ID, 12, false, NOW.minusHours(1));
		for (int index = 0; index < 20; index++) {
			insertCoupon(20L + index, "만료 " + index, true, NOW.minusDays(1), NOW);
			insertOwned(200L + index, MEMBER_ID, 20L + index, false, NOW.minusMinutes(index));
		}

		var result = read(MemberCouponFilterType.CURRENT, firstPage(20));

		assertThat(result.infos()).extracting(CouponResponseDto.MemberCouponInfo::couponId).containsExactly(12L);
		assertThat(result.pageInfo()).isEqualTo(new PageInfo(false, null, 1));
	}

	@Test
	@DisplayName("필터에 맞지 않는 쿠폰이 사이에 섞여 있어도 맞는 쿠폰만으로 페이지를 채우고 커서를 만든다")
	void fillsPagesWithMatchingCouponsOnly() {
		for (int index = 0; index < 6; index++) {
			boolean expired = index % 2 == 1;
			insertCoupon(12L + index, "쿠폰 " + index, true, NOW.minusDays(1), expired ? NOW : NOW.plusDays(1));
			insertOwned(101L + index, MEMBER_ID, 12L + index, false, NOW.minusMinutes(6 - index));
		}

		var first = read(MemberCouponFilterType.CURRENT, firstPage(2));

		assertThat(first.infos()).extracting(CouponResponseDto.MemberCouponInfo::couponId).containsExactly(16L, 14L);
		assertThat(first.pageInfo().hasNext()).isTrue();
		assertThat(first.pageInfo().currentSize()).isEqualTo(2);

		var second = read(MemberCouponFilterType.CURRENT, nextPage(2, cursorOf(first)));

		assertThat(second.infos()).extracting(CouponResponseDto.MemberCouponInfo::couponId).containsExactly(12L);
		assertThat(second.pageInfo()).isEqualTo(new PageInfo(false, null, 1));
	}

	@Test
	@DisplayName("페이지를 넘기는 사이에 만료된 쿠폰은 CURRENT의 다음 페이지에 나오지 않는다")
	void judgesNextPageAtItsOwnRequestTime() {
		LocalDateTime usableUntil = NOW.plusHours(1);
		for (long couponId = 12; couponId <= 14; couponId++) {
			insertCoupon(couponId, "쿠폰 " + couponId, true, NOW.minusDays(1),
				couponId == 12 ? usableUntil : NOW.plusDays(1));
			insertOwned(100 + couponId, MEMBER_ID, couponId, false, NOW.minusMinutes(20 - couponId));
		}
		var first = read(MemberCouponFilterType.CURRENT, firstPage(2));
		assertThat(first.infos()).extracting(CouponResponseDto.MemberCouponInfo::couponId).containsExactly(14L, 13L);
		assertThat(first.pageInfo().hasNext()).isTrue();

		given(timeProvider.now()).willReturn(usableUntil);
		var second = read(MemberCouponFilterType.CURRENT, nextPage(2, cursorOf(first)));

		assertThat(second.infos()).isEmpty();
		assertThat(second.pageInfo()).isEqualTo(new PageInfo(false, null, 0));
	}

	@Test
	@DisplayName("본인 보유만 발급시각·보유 ID 역순으로 반환하며 쿠폰 ID 순서와 혼동하지 않는다")
	void preservesOwnershipAndStableIssuanceOrder() {
		for (long id : List.of(12L, 13L, 14L)) {
			insertCoupon(id, "쿠폰 " + id, true, NOW.minusDays(1), NOW.plusDays(1));
		}
		insertOwned(300, MEMBER_ID, 14, false, NOW.minusMinutes(1));
		insertOwned(200, MEMBER_ID, 13, false, NOW);
		insertOwned(201, MEMBER_ID, 12, false, NOW);
		insertOwned(400, 8L, 12, true, NOW.plusMinutes(1));
		Statistics statistics = prepareMeasurement();

		var result = CouponResponseDto.MemberCouponInfos.from(service.getMyCoupons(MEMBER_ID, firstPage(20), null));

		assertThat(result.infos()).extracting(CouponResponseDto.MemberCouponInfo::couponId)
			.containsExactly(12L, 13L, 14L);
		assertThat(result.infos()).allMatch(info -> info.status() == MemberCouponStatus.AVAILABLE);
		assertRead(statistics);

		statistics = prepareMeasurement();
		assertThat(CouponResponseDto.MemberCouponInfos.from(service.getMyCoupons(8L, firstPage(20), null)).infos())
			.singleElement().satisfies(info -> {
				assertThat(info.couponId()).isEqualTo(12L);
				assertThat(info.status()).isEqualTo(MemberCouponStatus.USED);
			});
		assertRead(statistics);
	}

	@ParameterizedTest
	@ValueSource(longs = {7L, 999L})
	@DisplayName("보유 쿠폰이 없거나 미존재 회원이면 다른 회원의 쿠폰 없이 빈 목록을 반환한다")
	void returnsEmptyCollectionForMemberWithoutOwnedCoupons(long memberId) {
		insertCoupon(12, "타인 쿠폰", true, NOW.minusDays(1), NOW.plusDays(1));
		insertOwned(101, 8L, 12, false, NOW);
		Statistics statistics = prepareMeasurement();

		var result = CouponResponseDto.MemberCouponInfos.from(service.getMyCoupons(memberId, firstPage(20), null));

		assertThat(result.infos()).isEmpty();
		assertThat(result.pageInfo()).isEqualTo(new PageInfo(false, null, 0));

		assertRead(statistics);
	}

	@Test
	@DisplayName("사용·복원·재사용 및 최신 할인 정책을 다음 조회에 반영한다")
	void readsCurrentUsageAndPolicyAfterChanges() {
		insertCoupon(12, "원래 쿠폰", true, NOW.minusDays(1), NOW.plusDays(1));
		insertOwned(101, MEMBER_ID, 12, false, NOW);
		assertCurrentStatus(MemberCouponStatus.AVAILABLE);

		assertThat(memberCouponRepository.markUsed(101L, 88L, NOW)).isEqualTo(1);
		assertCurrentStatus(MemberCouponStatus.USED);

		assertThat(memberCouponRepository.restoreByReservationId(88L)).isEqualTo(1);
		jdbc.update("""
			UPDATE coupon SET name = '정률 쿠폰', description = '최대 만오천 원', discount_type = 'PERCENTAGE',
				discount_value = 15, min_payment_price = NULL, max_discount_amount = 15000 WHERE id = 12
			""");
		Statistics statistics = prepareMeasurement();
		assertThat(
			CouponResponseDto.MemberCouponInfos.from(service.getMyCoupons(MEMBER_ID, firstPage(20), null)).infos())
			.containsExactly(
				new CouponResponseDto.MemberCouponInfo(12L, "정률 쿠폰", "최대 만오천 원", DiscountType.PERCENTAGE,
					15, null, 15000, NOW.minusDays(1).toInstant(java.time.ZoneOffset.UTC),
					NOW.plusDays(1).toInstant(java.time.ZoneOffset.UTC), MemberCouponStatus.AVAILABLE));
		assertRead(statistics);

		assertThat(memberCouponRepository.reuseByReservationId(88L, NOW)).isEqualTo(1);
		assertCurrentStatus(MemberCouponStatus.USED);
	}

	@Test
	@DisplayName("마이크로초 시각과 보유 ID를 커서로 사용해 타인 쿠폰 없이 다음 페이지로 연결한다")
	void traversesOwnedCouponCursorAcrossTiedMicrosecondTimes() {
		LocalDateTime createdAt = NOW.plusNanos(123_456_000);
		for (long id : List.of(12L, 13L, 14L, 15L)) {
			insertCoupon(id, "쿠폰 " + id, true, NOW.minusDays(1), NOW.plusDays(1));
		}
		insertOwned(301, MEMBER_ID, 14, false, createdAt.minusNanos(1_000));
		insertOwned(199, MEMBER_ID, 15, false, createdAt);
		insertOwned(200, MEMBER_ID, 13, false, createdAt);
		insertOwned(201, MEMBER_ID, 12, false, createdAt);
		insertOwned(400, 8L, 12, true, createdAt.plusSeconds(1));
		insertOwned(198, 8L, 13, true, createdAt);
		Statistics statistics = prepareMeasurement();

		var first = CouponResponseDto.MemberCouponInfos.from(service.getMyCoupons(MEMBER_ID, firstPage(2), null));

		assertThat(first.infos()).extracting(CouponResponseDto.MemberCouponInfo::couponId).containsExactly(12L, 13L);
		assertThat(first.pageInfo().hasNext()).isTrue();
		assertThat(first.pageInfo().currentSize()).isEqualTo(2);
		CursorData cursor = cursorDecoder.decode(first.pageInfo().nextCursor(), CursorData.class);
		assertThat(cursor).isEqualTo(new CursorData(200L, createdAt));
		assertRead(statistics);

		statistics = prepareMeasurement();
		var second = CouponResponseDto.MemberCouponInfos
			.from(service.getMyCoupons(MEMBER_ID, nextPage(2, cursor), null));

		assertThat(second.infos()).extracting(CouponResponseDto.MemberCouponInfo::couponId).containsExactly(15L, 14L);
		assertThat(second.infos()).allMatch(info -> info.status() == MemberCouponStatus.AVAILABLE);
		assertThat(second.pageInfo()).isEqualTo(new PageInfo(false, null, 2));
		assertRead(statistics);
	}

	@Test
	@DisplayName("앞선 신규 발급과 커서 기준 보유 행 삭제가 있어도 남은 쿠폰을 건너뛰지 않는다")
	void preservesOwnedCouponCursorAfterInsertionAndAnchorDeletion() {
		for (long id : List.of(12L, 13L, 14L, 15L)) {
			insertCoupon(id, "쿠폰 " + id, true, NOW.minusDays(1), NOW.plusDays(1));
		}
		insertOwned(199, MEMBER_ID, 14, false, NOW);
		insertOwned(200, MEMBER_ID, 13, false, NOW);
		insertOwned(201, MEMBER_ID, 12, false, NOW);
		Statistics statistics = prepareMeasurement();
		var first = CouponResponseDto.MemberCouponInfos.from(service.getMyCoupons(MEMBER_ID, firstPage(2), null));
		assertThat(first.infos()).extracting(CouponResponseDto.MemberCouponInfo::couponId).containsExactly(12L, 13L);
		CursorData cursor = cursorDecoder.decode(first.pageInfo().nextCursor(), CursorData.class);
		assertRead(statistics);

		insertOwned(202, MEMBER_ID, 15, false, NOW.plusSeconds(1));
		jdbc.update("DELETE FROM member_coupon WHERE id = 200");
		statistics = prepareMeasurement();

		var second = CouponResponseDto.MemberCouponInfos
			.from(service.getMyCoupons(MEMBER_ID, nextPage(2, cursor), null));

		assertThat(second.infos()).extracting(CouponResponseDto.MemberCouponInfo::couponId).containsExactly(14L);
		assertThat(second.pageInfo()).isEqualTo(new PageInfo(false, null, 1));
		assertRead(statistics);
	}

	@Test
	@DisplayName("첫 페이지 크기만큼 보유한 회원에게 다음 커서를 발급하지 않는다")
	void returnsExactSizeOwnedCouponPageWithoutNextCursor() {
		insertCoupon(12, "첫 쿠폰", true, NOW.minusDays(1), NOW.plusDays(1));
		insertCoupon(13, "두 번째 쿠폰", true, NOW.minusDays(1), NOW.plusDays(1));
		insertOwned(101, MEMBER_ID, 12, false, NOW);
		insertOwned(102, MEMBER_ID, 13, false, NOW);
		Statistics statistics = prepareMeasurement();

		var result = CouponResponseDto.MemberCouponInfos.from(service.getMyCoupons(MEMBER_ID, firstPage(2), null));

		assertThat(result.infos()).extracting(CouponResponseDto.MemberCouponInfo::couponId).containsExactly(13L, 12L);
		assertThat(result.pageInfo()).isEqualTo(new PageInfo(false, null, 2));
		assertRead(statistics);
	}

	private CursorPageRequest firstPage(int size) {
		return new CursorPageRequest(size, null, null);
	}

	private CursorPageRequest nextPage(int size, CursorData cursor) {
		return new CursorPageRequest(size, cursor.id(), cursor.lastCreatedAt());
	}

	/** 필터를 넣은 조회, SQL 한 번과 읽는 열도 함께 확인 */
	private CouponResponseDto.MemberCouponInfos read(MemberCouponFilterType filterType, CursorPageRequest request) {
		Statistics statistics = prepareMeasurement();
		var result = CouponResponseDto.MemberCouponInfos.from(service.getMyCoupons(MEMBER_ID, request, filterType));
		assertRead(statistics);
		return result;
	}

	private List<MemberCouponStatus> readStatuses(MemberCouponFilterType filterType) {
		return read(filterType, firstPage(20)).infos().stream().map(CouponResponseDto.MemberCouponInfo::status)
			.toList();
	}

	private CursorData cursorOf(CouponResponseDto.MemberCouponInfos page) {
		return cursorDecoder.decode(page.pageInfo().nextCursor(), CursorData.class);
	}

	private void assertCurrentStatus(MemberCouponStatus expected) {
		Statistics statistics = prepareMeasurement();
		assertThat(
			CouponResponseDto.MemberCouponInfos.from(service.getMyCoupons(MEMBER_ID, firstPage(20), null)).infos())
			.singleElement()
			.satisfies(info -> assertThat(info.status()).isEqualTo(expected));
		assertRead(statistics);
	}

	private void insertCoupon(long id, String name, boolean active, LocalDateTime usableFrom,
		LocalDateTime usableUntil) {
		jdbc.update("""
			INSERT INTO coupon (id, promotion_id, event_date, name, discount_type, discount_value, min_payment_price,
				issue_start_at, issue_end_at, usable_from, usable_until, is_active, total_quantity,
				created_at, updated_at)
			VALUES (?, ?, '2026-01-01', ?, 'FIXED_AMOUNT', 10000, 50000, ?, ?, ?, ?, ?, 10, ?, ?)
			""", id, PromotionFixture.insert(jdbc), name, NOW.minusDays(1), NOW.plusDays(1), usableFrom, usableUntil,
			active, NOW, NOW);
	}

	private void insertOwned(long id, long memberId, long couponId, boolean used, LocalDateTime createdAt) {
		jdbc.update("""
			INSERT INTO member_coupon (id, member_id, coupon_id, issue_number, issued_at, used, created_at, updated_at)
			VALUES (?, ?, ?, ?, ?, ?, ?, ?)
			""", id, memberId, couponId, memberId, createdAt, used, createdAt, createdAt);
	}

	private Statistics prepareMeasurement() {
		entityManager.flush();
		entityManager.clear();
		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		statistics.clear();
		sqlCapture.statements.clear();
		return statistics;
	}

	private void assertRead(Statistics statistics) {
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		assertThat(statistics.getEntityLoadCount()).isZero();
		assertThat(selectedColumnCount()).isEqualTo(12);
		String sql = sqlCapture.statements.getFirst();
		String selected = sql.substring("select ".length(), sql.indexOf(" from "));
		assertThat(selected).doesNotContain(".member_id", ".reservation_id", ".used_at", ".issue_start_at",
			".issue_end_at", ".is_active", ".total_quantity", ".stock_prepared_at",
			".updated_at", ".created_by", ".updated_by");
		assertThat(sql).contains(" join coupon ", "limit ?").doesNotContain(" join member ", " for update",
			" for share");
	}

	private int selectedColumnCount() {
		String sql = sqlCapture.statements.getFirst();
		return sql.substring("select ".length(), sql.indexOf(" from ")).split(",").length;
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class ReadTestConfiguration {
		@Bean
		SqlCapture sqlCapture() {
			return new SqlCapture();
		}

		@Bean
		HibernatePropertiesCustomizer statementInspector(SqlCapture capture) {
			return properties -> properties.put("hibernate.session_factory.statement_inspector", capture);
		}
	}

	static class SqlCapture implements StatementInspector {
		private final List<String> statements = new ArrayList<>();

		@Override
		public String inspect(String sql) {
			statements.add(sql.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT).trim());
			return sql;
		}
	}
}
