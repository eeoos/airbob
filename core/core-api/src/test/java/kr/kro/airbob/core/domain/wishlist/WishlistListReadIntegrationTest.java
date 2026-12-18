package kr.kro.airbob.core.domain.wishlist;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.junit.jupiter.params.provider.EnumSource;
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

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.api.controller.v1.wishlist.response.WishlistResponseDto;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.support.cursor.dto.CursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest.CursorPageRequest;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse.PageInfo;
import kr.kro.airbob.core.support.cursor.util.CursorDecoder;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@ContainerDataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@ActiveProfiles("test")
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class,
	WishlistService.class, WishlistReader.class, WishlistWriter.class, MemberReader.class, AccommodationReader.class,
	CursorPageInfoCreator.class, CursorEncoder.class, CursorDecoder.class,
	WishlistListReadIntegrationTest.ReadTestConfiguration.class})
@DisplayName("위시리스트 목록·저장 선택 MySQL 조회 계약")
class WishlistListReadIntegrationTest {

	private static final long OWNER_ID = 7L;

	@Autowired
	private WishlistService service;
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

	@BeforeEach
	void fixture() {
		jdbc.update(
			"""
				INSERT INTO member (id, nickname, status, updated_at, email, password, role, created_at)
				VALUES (7, 'owner', 'ACTIVE', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', 'MEMBER', NOW(6)), (8, 'other', 'ACTIVE', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', 'MEMBER', NOW(6)), (9, 'empty', 'ACTIVE', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', 'MEMBER', NOW(6))
				""");
		// 게시 숙소 31·33은 각자의 주소·인원 정책 필수, 비공개 숙소 32는 둘 다 없음
		jdbc.update("""
			INSERT INTO address (id, country, city, district, updated_at, street, postal_code, latitude, longitude)
			VALUES (31, '대한민국', '서울', '마포구', NOW(6), '양화로', '04000', 37.5665, 126.978),
				(33, '대한민국', '서울', '마포구', NOW(6), '양화로', '04000', 37.5665, 126.978)
			""");
		jdbc.update("""
			INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, updated_at)
			VALUES (31, 2, 0, 0, NOW(6)), (33, 2, 0, 0, NOW(6))
			""");
		jdbc.update(
			"""
				INSERT INTO accommodation (id, name, member_id, address_id, occupancy_policy_id, thumbnail_url, status,
					accommodation_uid, check_in_time, check_out_time, time_zone_id, updated_at, currency, created_at,
					description, type, base_price)
				VALUES (31, '공개 숙소', 7, 31, 31, '/stay.jpg', 'PUBLISHED', UUID_TO_BIN(UUID()),
					'15:00:00', '11:00:00', 'Asia/Seoul', NOW(6), 'KRW', NOW(6), '설명', 'HOUSE', 100000),
					(32, '비공개 숙소', 7, NULL, NULL, '/private.jpg', 'UNPUBLISHED', UUID_TO_BIN(UUID()),
					'15:00:00', '11:00:00', 'Asia/Seoul', NOW(6), 'KRW', NOW(6), '설명', 'HOUSE', 100000),
					(33, '사진 없는 숙소', 7, 33, 33, NULL, 'PUBLISHED', UUID_TO_BIN(UUID()),
					'15:00:00', '11:00:00', 'Asia/Seoul', NOW(6), 'KRW', NOW(6), '설명', 'HOUSE', 100000)
				""");
		jdbc.update("""
			INSERT INTO wishlist (id, name, member_id, status, created_at, updated_at)
			VALUES (44, '빈 여행', 7, 'ACTIVE', '2026-07-02 00:00:00', NOW(6)),
				(43, '함께 여행', 7, 'ACTIVE', '2026-07-02 00:00:00', NOW(6)),
				(42, '겨울 여행', 7, 'ACTIVE', '2026-07-02 00:00:00', NOW(6)),
				(41, '지난 여행', 7, 'ACTIVE', '2026-07-01 00:00:00', NOW(6)),
				(45, '삭제 여행', 7, 'DELETED', '2026-07-03 00:00:00', NOW(6)),
				(46, '타인 여행', 8, 'ACTIVE', '2026-07-03 00:00:00', NOW(6))
			""");
		jdbc.update("""
			INSERT INTO wishlist_accommodation (id, wishlist_id, accommodation_id, created_at, updated_at)
			VALUES (501, 43, 31, '2026-07-02 00:00:00', NOW(6)),
				(502, 42, 31, '2026-07-01 00:00:00', NOW(6)), (503, 42, 32, '2026-07-02 00:00:00', NOW(6)),
				(504, 41, 33, '2026-07-01 00:00:00', NOW(6)), (505, 45, 31, '2026-07-03 00:00:00', NOW(6)),
				(506, 46, 31, '2026-07-03 00:00:00', NOW(6))
			""");
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@DisplayName("일반 목록과 선택 모달의 공유 JSON에 게시된 숙소 기준 개수·표지·연결 ID를 담는다")
	void returnsSharedFrontendContract(boolean selection) throws Exception {
		var result = read(OWNER_ID, selection ? 31L : null, firstPage(20));

		try (var fixture = new ClassPathResource("contracts/wishlist-list-with-membership.json").getInputStream()) {
			ObjectNode expected = (ObjectNode)objectMapper.readTree(fixture);
			if (!selection) {
				expected.get("wishlists").forEach(row -> {
					((ObjectNode)row).putNull("is_contained");
					((ObjectNode)row).putNull("wishlist_accommodation_id");
				});
			}
			assertThat(objectMapper.readTree(objectMapper.writeValueAsString(result))).isEqualTo(expected);
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@DisplayName("같은 생성시각과 더 오래된 시각의 경계를 중복·누락 없이 넘는다")
	void preservesCursorAcrossTiedTimes(boolean selection) {
		Long accommodationId = selection ? 31L : null;
		var first = read(OWNER_ID, accommodationId, firstPage(2));
		assertThat(first.wishlists()).extracting(WishlistResponseDto.WishlistInfo::id).containsExactly(44L, 43L);
		assertThat(first.pageInfo().hasNext()).isTrue();
		CursorData cursor = cursorDecoder.decode(first.pageInfo().nextCursor(), CursorData.class);
		assertThat(cursor.id()).isEqualTo(43L);

		var second = read(OWNER_ID, accommodationId, CursorPageRequest.builder().size(2)
			.lastId(cursor.id()).lastCreatedAt(cursor.lastCreatedAt()).build());
		assertThat(second.wishlists()).extracting(WishlistResponseDto.WishlistInfo::id).containsExactly(42L, 41L);
		assertThat(second.pageInfo()).isEqualTo(new PageInfo(false, null, 2));
		if (selection) {
			assertThat(second.wishlists().getFirst().wishlistAccommodationId()).isEqualTo(502L);
			assertThat(second.wishlists().getLast().isContained()).isFalse();
		}
	}

	@ParameterizedTest
	@EnumSource(AccommodationStatus.class)
	@DisplayName("게시된 숙소만 숙소 수·표지·선택한 숙소의 포함 여부에 넣는다")
	void countsOnlyPublishedAccommodations(AccommodationStatus status) {
		jdbc.update("UPDATE accommodation SET status = ? WHERE id = 31", status.name());
		boolean visible = status == AccommodationStatus.PUBLISHED;

		var result = read(OWNER_ID, 31L, firstPage(20));

		assertThat(result.wishlists()).filteredOn(info -> info.id() == 43L).singleElement().satisfies(info -> {
			assertThat(info.wishlistItemCount()).isEqualTo(visible ? 1L : 0L);
			assertThat(info.thumbnailImageUrl()).isEqualTo(visible ? "/stay.jpg" : null);
			assertThat(info.isContained()).isEqualTo(visible);
			assertThat(info.wishlistAccommodationId()).isEqualTo(visible ? 501L : null);
		});
	}

	@Test
	@DisplayName("사진이 없거나 숨은 숙소만 있는 목록도 빠지지 않고 표지는 null이다")
	void keepsListsWithoutVisiblePhotos() {
		jdbc.update("UPDATE accommodation SET thumbnail_url = NULL WHERE id = 31");

		var result = read(OWNER_ID, 31L, firstPage(20));

		assertThat(result.wishlists()).extracting(WishlistResponseDto.WishlistInfo::id).containsExactly(44L, 43L, 42L,
			41L);
		assertThat(result.wishlists()).allMatch(info -> info.thumbnailImageUrl() == null);
		assertThat(result.wishlists()).extracting(WishlistResponseDto.WishlistInfo::wishlistItemCount)
			.containsExactly(0L, 1L, 1L, 1L);
	}

	@Test
	@DisplayName("여러 목록의 표지가 같은 숙소여도 각 위시리스트를 한 번만 반환한다")
	void sharedThumbnailDoesNotMultiplyRows() {
		var result = read(OWNER_ID, 31L, firstPage(20));

		assertThat(result.wishlists()).extracting(WishlistResponseDto.WishlistInfo::id).containsExactly(44L, 43L, 42L,
			41L);
		assertThat(result.wishlists()).filteredOn(info -> info.id() == 43L || info.id() == 42L)
			.extracting(WishlistResponseDto.WishlistInfo::thumbnailImageUrl).containsExactly("/stay.jpg", "/stay.jpg");
	}

	@ParameterizedTest
	@ValueSource(longs = {32L, 999L})
	@DisplayName("저장되지 않았거나 게시되지 않은 숙소는 모든 목록에서 false·null이다")
	void reportsHiddenOrUnsavedAccommodationAsNotContained(long accommodationId) {
		var result = read(OWNER_ID, accommodationId, firstPage(20));

		assertThat(result.wishlists()).allSatisfy(info -> {
			assertThat(info.isContained()).isFalse();
			assertThat(info.wishlistAccommodationId()).isNull();
		});
	}

	@ParameterizedTest
	@ValueSource(longs = {9L, 999L})
	@DisplayName("보유 목록이 없거나 미존재 회원이면 빈 마지막 페이지를 반환한다")
	void returnsEmptyPageWithoutOtherMembersLists(long memberId) {
		var result = read(memberId, 31L, firstPage(20));

		assertThat(result.wishlists()).isEmpty();
		assertThat(result.pageInfo()).isEqualTo(new PageInfo(false, null, 0));
	}

	@Test
	@DisplayName("이름 변경과 마지막 저장 삭제 후 개수·사진·선택 상태를 다시 읽는다")
	void reflectsRenameAndLastMembershipRemoval() {
		read(OWNER_ID, 31L, firstPage(20));
		service.updateWishlist(43L, "변경한 여행", OWNER_ID);
		service.deleteWishlistAccommodation(501L, OWNER_ID);

		var result = read(OWNER_ID, 31L, firstPage(20));

		assertThat(result.wishlists()).filteredOn(info -> info.id() == 43L).singleElement().satisfies(info -> {
			assertThat(info.name()).isEqualTo("변경한 여행");
			assertThat(info.wishlistItemCount()).isZero();
			assertThat(info.thumbnailImageUrl()).isNull();
			assertThat(info.isContained()).isFalse();
			assertThat(info.wishlistAccommodationId()).isNull();
		});
	}

	private CursorPageRequest firstPage(int size) {
		return CursorPageRequest.builder().size(size).build();
	}

	private WishlistResponseDto.WishlistInfos read(long memberId, Long accommodationId, CursorPageRequest request) {
		entityManager.flush();
		entityManager.clear();
		entityManagerFactory.unwrap(SessionFactory.class).getStatistics().clear();
		sqlCapture.statements.clear();
		var result = WishlistResponseDto.WishlistInfos.of(
			service.getWishlists(request, memberId, accommodationId), accommodationId != null);
		// 목록 한 페이지는 요약 한 번, 목록이 있으면 표지 한 번
		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(result.wishlists().isEmpty() ? 1 : 2);
		assertThat(statistics.getEntityLoadCount()).isZero();
		assertThat(sqlCapture.statements.getFirst()).startsWith("select")
			.doesNotContain(" join member ", " for update");
		if (!result.wishlists().isEmpty()) {
			assertThat(sqlCapture.statements.getLast()).contains("limit 1");
		}
		return result;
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
