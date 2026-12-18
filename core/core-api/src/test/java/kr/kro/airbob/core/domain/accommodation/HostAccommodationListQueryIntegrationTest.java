package kr.kro.airbob.core.domain.accommodation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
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
import org.junit.jupiter.params.provider.EnumSource;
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
import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponseDto.HostAccommodationInfo;
import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponseDto.HostAccommodationInfos;
import kr.kro.airbob.core.api.controller.v1.accommodation.response.AddressResponseDto.AddressSummaryInfo;
import kr.kro.airbob.core.domain.accommodation.cache.AccommodationDetailCache;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationAvailabilityReader;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import kr.kro.airbob.core.support.cursor.dto.CursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest.CursorPageRequest;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse.PageInfo;
import kr.kro.airbob.core.support.cursor.util.CursorDecoder;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import tools.jackson.databind.ObjectMapper;

@ContainerDataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@ActiveProfiles("test")
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
@Import({
	ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class,
	AccommodationQueryService.class,
	ReservationAvailabilityReader.class, AccommodationReader.class,
	CursorPageInfoCreator.class, CursorEncoder.class, CursorDecoder.class,
	HostAccommodationListQueryIntegrationTest.SqlCaptureConfiguration.class
})
@DisplayName("호스트 숙소 목록 projection MySQL 통합 테스트")
class HostAccommodationListQueryIntegrationTest {

	private static final LocalDateTime CREATED_AT = LocalDateTime.parse("2026-09-07T01:02:03.123456");

	@Autowired
	private AccommodationQueryService service;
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
	private ReservationInventoryManager inventoryManager;
	@MockitoBean
	private BookingWindowProvider bookingWindowProvider;
	@MockitoBean
	private AccommodationDetailReader detailReader;
	@MockitoBean
	private AccommodationDetailCache detailCache;

	@BeforeEach
	void setUp() {
		jdbc.update(
			"""
				INSERT INTO member (id, nickname, status, updated_at, email, password, role, created_at)
				VALUES (7, 'host', 'ACTIVE', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', 'MEMBER', NOW(6)), (8, 'other', 'ACTIVE', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', 'MEMBER', NOW(6))
				""");
	}

	@ParameterizedTest
	@EnumSource(value = AccommodationStatus.class, names = {"PUBLISHED", "DRAFT", "UNPUBLISHED"})
	@DisplayName("각 상태에서 열 개 컬럼만 읽고 호스트·정렬·커서·마지막 페이지를 보존한다")
	void paginatesWithOnlyResponseAndCursorColumns(AccommodationStatus status) {
		// 게시 숙소는 게시 제약(chk_accommodation_published)으로 빈 값 불가
		boolean incompleteAllowed = status != AccommodationStatus.PUBLISHED;
		for (long id = 31; id <= 34; id++) {
			insertAccommodation(id, 7, status, incompleteAllowed && id == 34);
		}
		jdbc.update("UPDATE accommodation SET created_at = ? WHERE id = 31", CREATED_AT.minusDays(1));
		insertAccommodation(35, 8, status, false);
		insertAccommodation(36, 7, status == AccommodationStatus.PUBLISHED
			? AccommodationStatus.DRAFT : AccommodationStatus.PUBLISHED, false);
		insertAccommodation(37, 7, AccommodationStatus.DELETED, false);

		HostAccommodationInfos first = find(7, status, null, 2);
		assertThat(first.accommodations()).extracting(HostAccommodationInfo::id).containsExactly(34L, 33L);
		assertThat(first.pageInfo().hasNext()).isTrue();
		assertThat(first.pageInfo().currentSize()).isEqualTo(2);
		if (incompleteAllowed) {
			assertThat(first.accommodations().getFirst().addressSummary())
				.isEqualTo(new AddressSummaryInfo(null, null, null, null));
			assertThat(first.accommodations().getFirst().name()).isNull();
		} else {
			assertThat(first.accommodations().getFirst().name()).isEqualTo("서울 하우스 34");
		}
		assertThat(first.accommodations().getLast().name()).isEqualTo("서울 하우스 33");
		assertThat(first.accommodations().getLast().thumbnailUrl()).isEqualTo("/stay.jpg");
		assertThat(first.accommodations().getLast().type()).isEqualTo("APARTMENT");
		assertThat(first.accommodations().getLast().status()).isEqualTo(status);
		assertThat(first.accommodations().getLast().createdAt())
			.isEqualTo(Instant.parse("2026-09-07T01:02:03.123456Z"));
		CursorData cursor = cursorDecoder.decode(first.pageInfo().nextCursor(), CursorData.class);
		assertThat(cursor).isEqualTo(new CursorData(33L, CREATED_AT));

		HostAccommodationInfos second = find(7, status, cursor, 2);
		assertThat(second.accommodations()).extracting(HostAccommodationInfo::id).containsExactly(32L, 31L);
		assertThat(second.pageInfo()).isEqualTo(new PageInfo(false, null, 2));

		HostAccommodationInfos tail = find(7, status, new CursorData(31L, CREATED_AT.minusDays(1)), 2);
		assertEmpty(tail);
		assertOnlyResponseAndCursorColumns();
	}

	@Test
	@DisplayName("상태 필터가 없으면 삭제된 숙소를 제외한 응답이 프론트 계약과 일치한다")
	void unfilteredListMatchesFrontendContract() throws Exception {
		insertAccommodation(31, 7, AccommodationStatus.PUBLISHED, false);
		insertAccommodation(32, 7, AccommodationStatus.UNPUBLISHED, false);
		insertAccommodation(33, 7, AccommodationStatus.DRAFT, true);
		insertAccommodation(34, 7, AccommodationStatus.DELETED, false);
		insertAccommodation(35, 8, AccommodationStatus.PUBLISHED, false);

		HostAccommodationInfos response = find(7, null, null, 20);

		try (var fixture = new ClassPathResource("contracts/host-accommodation-list.json").getInputStream()) {
			assertThat(objectMapper.readTree(objectMapper.writeValueAsString(response)))
				.isEqualTo(objectMapper.readTree(fixture));
		}
		assertOnlyResponseAndCursorColumns();
	}

	@Test
	@DisplayName("삭제 상태 요청과 숙소 없는 호스트는 빈 마지막 페이지를 반환한다")
	void deletedFilterAndHostWithoutListingsReturnEmptyPage() {
		insertAccommodation(31, 7, AccommodationStatus.DELETED, false);
		assertEmpty(find(7, AccommodationStatus.DELETED, null, 20));
		assertEmpty(find(8, null, null, 20));
		assertOnlyResponseAndCursorColumns();
	}

	private HostAccommodationInfos find(long hostId, AccommodationStatus status, CursorData cursor, int size) {
		entityManager.flush();
		entityManager.clear();
		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		statistics.clear();
		sqlCapture.statements.clear();
		HostAccommodationInfos result = HostAccommodationInfos.from(service.getMyAccommodations(hostId,
			CursorPageRequest.builder().size(size)
				.lastId(cursor == null ? null : cursor.id())
				.lastCreatedAt(cursor == null ? null : cursor.lastCreatedAt()).build(),
			status));
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
		return result;
	}

	private void assertOnlyResponseAndCursorColumns() {
		assertThat(sqlCapture.statements).hasSize(1);
		String sql = sqlCapture.statements.getFirst();
		String select = sql.substring("select ".length(), sql.indexOf(" from "));
		assertThat(select.split(",")).hasSize(10);
		assertThat(sql).contains("left join address");
		assertThat(entityManagerFactory.unwrap(SessionFactory.class).getStatistics().getEntityLoadCount()).isZero();
	}

	private void assertEmpty(HostAccommodationInfos result) {
		assertThat(result.accommodations()).isEmpty();
		assertThat(result.pageInfo()).isEqualTo(new PageInfo(false, null, 0));
	}

	private void insertAccommodation(long id, long hostId, AccommodationStatus status, boolean incomplete) {
		// 주소·인원 정책은 숙소마다 한 행(uk_accommodation_address·uk_accommodation_occupancy_policy)
		Long addressId = null;
		Long policyId = null;
		if (!incomplete) {
			addressId = id + 1000;
			policyId = id + 1000;
			jdbc.update("""
				INSERT INTO address (id, country, state, city, district, street, detail, postal_code, updated_at,
					latitude, longitude)
				VALUES (?, '대한민국', '서울특별시', '서울', '마포구', '양화로', '101호', '04000', NOW(6), 37.5665, 126.978)
				""", addressId);
			jdbc.update("""
				INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, updated_at)
				VALUES (?, 4, 0, 0, NOW(6))
				""", policyId);
		}
		jdbc.update(
			"""
				INSERT INTO accommodation
					(id, name, description, base_price, member_id, address_id, occupancy_policy_id, thumbnail_url, type,
					status, accommodation_uid, check_in_time, check_out_time, time_zone_id, created_at, updated_at, currency)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, UUID_TO_BIN(UUID()),
					'15:00:00', '11:00:00', 'Asia/Seoul', ?, NOW(6), 'KRW')
				""",
			id, incomplete ? null : "서울 하우스 " + id, incomplete ? null : "설명",
			incomplete ? null : 100_000L, hostId, addressId, policyId,
			incomplete ? null : "/stay.jpg", incomplete ? null : "APARTMENT", status.name(), CREATED_AT);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class SqlCaptureConfiguration {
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
