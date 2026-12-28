package kr.kro.airbob.core.domain.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import io.awspring.cloud.s3.S3Template;
import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationCommandService;
import kr.kro.airbob.core.domain.accommodation.AccommodationPatch;
import kr.kro.airbob.core.domain.accommodation.AccommodationUpdate;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.domain.search.infrastructure.elasticsearch.ElasticsearchAccommodationIndexAliasBootstrap;
import kr.kro.airbob.core.domain.search.messaging.AccommodationSearchRefreshPublisher;
import kr.kro.airbob.testsupport.SharedElasticsearch;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * 숙소 변경부터 검색 문서까지(MySQL과 공유 ES)
 * 색인 처리는 리스너 대신 색인 서비스를 직접 불러 겹치는 순서를 고정
 */
@DisplayName("숙소 검색 색인 명세 시나리오(MySQL·Elasticsearch)")
@SpringBootTest(properties = {"spring.cloud.aws.s3.enabled=false", "accommodation.detail-cache.enabled=false"})
@ActiveProfiles("test")
@ExtendWith(SharedElasticsearch.CleanupExtension.class)
class AccommodationSearchIndexingIntegrationTest extends ContainerContextTest {

	private static final String STALE_INDEXER = "stale-indexer";
	private static final String INDEX = "accommodations";

	@Autowired
	AccommodationIndexingService indexingService;
	@Autowired
	AccommodationCommandService commandService;
	@Autowired
	AccommodationSearchRefreshPublisher refreshPublisher;
	@Autowired
	AccommodationRepository accommodationRepository;
	@Autowired
	MemberRepository memberRepository;
	@Autowired
	ElasticsearchClient esClient;
	@Autowired
	PlatformTransactionManager transactionManager;
	@Autowired
	JdbcTemplate jdbc;
	@MockitoBean
	S3Template s3Template;
	@MockitoBean
	S3Client s3Client;
	@MockitoSpyBean
	AccommodationDocumentBuilder documentBuilder;

	/** 멈출 색인 처리의 신호, 이름이 STALE_INDEXER인 스레드만 스냅샷을 읽은 뒤 멈춤 */
	private final AtomicReference<Pause> pause = new AtomicReference<>();
	private long host;

	@DynamicPropertySource
	static void elasticsearch(DynamicPropertyRegistry registry) {
		registry.add("spring.elasticsearch.uris", SharedElasticsearch::uri);
	}

	@BeforeEach
	void setUp() {
		new ElasticsearchAccommodationIndexAliasBootstrap(esClient).ensureReady();
		host = new TransactionTemplate(transactionManager).execute(status -> memberRepository.save(Member.builder()
			.email(UUID.randomUUID() + "@example.test").nickname("호스트").password("synthetic-password-hash").build())
			.getId());
		willAnswer(invocation -> {
			Object document = invocation.callRealMethod();
			Pause current = pause.get();
			if (current != null && STALE_INDEXER.equals(Thread.currentThread().getName())) {
				current.snapshotRead().countDown();
				assertThat(current.resume().await(30, TimeUnit.SECONDS)).isTrue();
			}
			return document;
		}).given(documentBuilder).buildAccommodationDocument(any());
	}

	@Nested
	@DisplayName("겹친 색인")
	class OverlappingIndexingTest {

		@ParameterizedTest
		@ValueSource(strings = {"UNPUBLISHED", "DELETED"})
		@DisplayName("게시 상태를 읽고 멈춘 색인이 게시 중단·삭제 반영 뒤에 끝나면, 삭제 기록 보존 시간(index.gc_deletes)이 지났어도 숨김 문서가 남는다")
		void staleSnapshotDoesNotResurrectHiddenDocument(String status) throws Exception {
			long id = accommodation("PUBLISHED");
			UUID uid = uid(id);
			indexingService.refreshAccommodationIndex(uid);
			// 늦은 저장이 보존 시간 뒤에 끝나는 경우를 바로 재현
			esClient.indices().putSettings(settings -> settings.index(INDEX)
				.settings(index -> index.gcDeletes(time -> time.time("0s"))));

			indexAfter(uid, () -> {
				if (status.equals("UNPUBLISHED")) {
					commandService.unpublishAccommodation(id, host);
				} else {
					commandService.deleteAccommodation(id, host);
				}
				indexingService.refreshAccommodationIndex(uid);
			});

			assertHidden(uid, status);
		}

		@Test
		@DisplayName("옛 요금을 읽고 멈춘 색인이 새 요금 반영 뒤에 끝나도 새 요금이 남는다")
		void staleSnapshotDoesNotOverwriteNewerPrice() throws Exception {
			long id = accommodation("PUBLISHED");
			UUID uid = uid(id);
			indexingService.refreshAccommodationIndex(uid);

			indexAfter(uid, () -> {
				commandService.updateAccommodation(id, price(200_000L), host);
				indexingService.refreshAccommodationIndex(uid);
			});

			assertThat(document(uid)).get().extracting(AccommodationDocument::basePrice).isEqualTo(200_000L);
		}

		@Test
		@DisplayName("게시 중단을 읽고 멈춘 색인이 다시 게시 반영 뒤에 끝나도 문서를 숨기지 않는다")
		void staleHidingDoesNotHideRepublishedDocument() throws Exception {
			long id = accommodation("UNPUBLISHED");
			UUID uid = uid(id);

			indexAfter(uid, () -> {
				commandService.publishAccommodation(id, host);
				indexingService.refreshAccommodationIndex(uid);
			});

			assertThat(document(uid)).get().extracting(AccommodationDocument::status).isEqualTo("PUBLISHED");
		}
	}

	@Nested
	@DisplayName("반복과 늦은 처리")
	class RepeatedIndexingTest {

		@Test
		@DisplayName("같은 갱신을 두 번 처리해도 게시 숙소는 문서 하나, 게시 중단 숙소는 숨김 문서 하나이고 오류가 없다")
		void processingTheSameRefreshTwiceIsIdempotent() throws Exception {
			long published = accommodation("PUBLISHED");
			long unpublished = accommodation("UNPUBLISHED");

			for (int attempt = 0; attempt < 2; attempt++) {
				indexingService.refreshAccommodationIndex(uid(published));
				indexingService.refreshAccommodationIndex(uid(unpublished));
			}

			assertThat(document(uid(published))).get().extracting(AccommodationDocument::basePrice)
				.isEqualTo(100_000L);
			assertHidden(uid(unpublished), "UNPUBLISHED");
		}

		@Test
		@DisplayName("숙소 행이 없는 UID의 갱신은 문서를 쓰지 않고 오류도 없다")
		void writesNothingForMissingAccommodation() throws Exception {
			UUID missing = UUID.randomUUID();

			indexingService.refreshAccommodationIndex(missing);

			assertThat(document(missing)).isEmpty();
		}

		@Test
		@DisplayName("게시 중단 때의 갱신을 다시 게시한 뒤에 처리하면 지금 상태의 문서가 남는다")
		void lateRefreshRebuildsCurrentState() throws Exception {
			long id = accommodation("PUBLISHED");
			UUID uid = uid(id);
			commandService.unpublishAccommodation(id, host);
			commandService.publishAccommodation(id, host);

			indexingService.refreshAccommodationIndex(uid);

			assertThat(document(uid)).get().extracting(AccommodationDocument::status).isEqualTo("PUBLISHED");
		}
	}

	@Nested
	@DisplayName("검색 번호")
	class SearchVersionTest {

		@Test
		@DisplayName("검색 갱신을 요청한 트랜잭션이 커밋되면 몇 번을 요청했든 그 숙소의 이벤트 한 건과 번호 하나가 늘고, 되돌려지면 그대로다")
		void increasesOncePerCommittedTransaction() {
			UUID uid = UUID.randomUUID();
			TransactionTemplate transaction = new TransactionTemplate(transactionManager);

			transaction.executeWithoutResult(status -> {
				refreshPublisher.requestRefresh(uid);
				refreshPublisher.requestRefresh(uid);
			});
			long afterFirst = version(uid);
			transaction.executeWithoutResult(status -> refreshPublisher.requestRefresh(uid));
			long afterSecond = version(uid);
			transaction.executeWithoutResult(status -> {
				refreshPublisher.requestRefresh(uid);
				status.setRollbackOnly();
			});

			assertThat(afterFirst).isEqualTo(1);
			assertThat(afterSecond).isEqualTo(2);
			assertThat(version(uid)).isEqualTo(2);
			assertThat(events(uid)).isEqualTo(2);
		}

		@Test
		@DisplayName("검색 갱신을 요청한 트랜잭션 안에 새 트랜잭션이 끼어들어도, 새 트랜잭션의 요청은 그 커밋 때, 바깥 요청은 바깥 커밋 때 이벤트 한 건과 번호 하나가 는다")
		void keepsPendingRequestsAcrossSuspendedTransaction() {
			UUID outer = UUID.randomUUID();
			UUID inner = UUID.randomUUID();
			UUID innerOfRolledBack = UUID.randomUUID();
			TransactionTemplate transaction = new TransactionTemplate(transactionManager);
			TransactionTemplate requiresNew = new TransactionTemplate(transactionManager);
			requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

			// 새 트랜잭션 앞뒤로 같은 숙소를 요청해도 바깥 트랜잭션의 요청은 하나
			transaction.executeWithoutResult(status -> {
				refreshPublisher.requestRefresh(outer);
				requiresNew.executeWithoutResult(innerStatus -> refreshPublisher.requestRefresh(inner));
				refreshPublisher.requestRefresh(outer);
			});
			// 바깥 트랜잭션이 되돌려져도 먼저 커밋한 새 트랜잭션의 요청은 남음
			transaction.executeWithoutResult(status -> {
				requiresNew.executeWithoutResult(innerStatus -> refreshPublisher.requestRefresh(innerOfRolledBack));
				status.setRollbackOnly();
			});

			assertThat(version(outer)).isEqualTo(1);
			assertThat(version(inner)).isEqualTo(1);
			assertThat(version(innerOfRolledBack)).isEqualTo(1);
			assertThat(events(outer)).isEqualTo(1);
			assertThat(events(inner)).isEqualTo(1);
		}

		@Test
		@DisplayName("숙소 행을 잠근 변경과 그 숙소 행을 기다리는 검색 갱신 요청이 겹쳐도 교착 없이 둘 다 커밋된다")
		void doesNotDeadlockWithAccommodationRowLock() throws Exception {
			long id = accommodation("PUBLISHED");
			UUID uid = uid(id);
			CountDownLatch locked = new CountDownLatch(1);
			CountDownLatch requested = new CountDownLatch(1);
			TransactionTemplate transaction = new TransactionTemplate(transactionManager);

			// 숙소 행을 잠근 뒤에야 출발해 검색 갱신을 요청하고 숙소 행 공유 잠금을 기다리는 쪽(예: 결제 확정)
			CompletableFuture<Void> waiting = CompletableFuture.runAsync(() -> transaction.executeWithoutResult(
				status -> {
					await(locked);
					refreshPublisher.requestRefresh(uid);
					requested.countDown();
					jdbc.queryForObject("SELECT id FROM accommodation WHERE id = ? FOR SHARE", Long.class, id);
				}));
			// 숙소 행을 먼저 잠그고, 상대의 갱신 요청이 끝난 뒤 검색 갱신을 요청하는 쪽(예: 호스트의 숙소 변경)
			transaction.executeWithoutResult(status -> {
				jdbc.queryForObject("SELECT id FROM accommodation WHERE id = ? FOR UPDATE", Long.class, id);
				locked.countDown();
				await(requested);
				refreshPublisher.requestRefresh(uid);
			});
			waiting.get(30, TimeUnit.SECONDS);

			assertThat(version(uid)).isEqualTo(2);
		}
	}

	private static void await(CountDownLatch latch) {
		try {
			assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(exception);
		}
	}

	/** 멈춘 색인 처리가 스냅샷을 읽은 사이에 newer를 끝내고, 멈춘 처리를 마저 끝냄 */
	private void indexAfter(UUID uid, Runnable newer) throws Exception {
		Pause current = new Pause(new CountDownLatch(1), new CountDownLatch(1));
		pause.set(current);
		CompletableFuture<Void> stale = CompletableFuture.runAsync(() -> indexingService.refreshAccommodationIndex(uid),
			command -> new Thread(command, STALE_INDEXER).start());
		assertThat(current.snapshotRead().await(30, TimeUnit.SECONDS)).isTrue();
		try {
			newer.run();
		} finally {
			current.resume().countDown();
		}
		stale.get(30, TimeUnit.SECONDS);
		pause.set(null);
	}

	/** 게시에 필요한 정보와 사진 한 장을 갖춘 숙소(요금 100,000원) */
	private long accommodation(String status) {
		return new TransactionTemplate(transactionManager).execute(transaction -> {
			long id = accommodationRepository
				.save(Accommodation.createAccommodation(memberRepository.findById(host).orElseThrow())).getId();
			jdbc.update(
				"INSERT INTO address (country, state, city, district, street, postal_code, latitude, longitude, "
					+ "updated_at) VALUES ('대한민국', '서울특별시', '서울', '마포구', '양화로', '04000', 37.5665, 126.978, "
					+ "NOW(6))");
			long address = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
			jdbc.update("INSERT INTO occupancy_policy (max_occupancy, infant_occupancy, pet_occupancy, updated_at) "
				+ "VALUES (4, 0, 0, NOW(6))");
			long policy = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
			jdbc.update("UPDATE accommodation SET status = ?, name = '이름', description = '설명', type = 'HOUSE', "
				+ "base_price = 100000, currency = 'KRW', time_zone_id = 'Asia/Seoul', address_id = ?, "
				+ "occupancy_policy_id = ?, thumbnail_url = 'https://cdn.test/a.png' WHERE id = ?", status, address,
				policy, id);
			jdbc.update("INSERT INTO accommodation_image (accommodation_id, image_url, created_at, updated_at) "
				+ "VALUES (?, 'https://cdn.test/a.png', NOW(6), NOW(6))", id);
			return id;
		});
	}

	private static AccommodationUpdate price(long basePrice) {
		return new AccommodationUpdate(new AccommodationPatch(null, null, basePrice, null, null, null, null), null,
			null, null);
	}

	private UUID uid(long id) {
		return jdbc.queryForObject("SELECT BIN_TO_UUID(accommodation_uid) FROM accommodation WHERE id = ?",
			UUID.class, id);
	}

	private long version(UUID uid) {
		return jdbc.queryForObject(
			"SELECT version FROM accommodation_search_version WHERE accommodation_uid = UUID_TO_BIN(?)", Long.class,
			uid.toString());
	}

	/** 이 숙소 UID로 남은 검색 갱신 이벤트 수(검색 이벤트의 키는 숙소 UID) */
	private long events(UUID uid) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE aggregate_id = ?", Long.class,
			uid.toString());
	}

	/** id·status만 담긴 숨김 문서이고 검색 질의의 게시 상태 필터에 걸림 */
	private void assertHidden(UUID uid, String status) throws IOException {
		assertThat(document(uid)).contains(AccommodationDocument.builder().id(uid.toString()).status(status).build());
	}

	private Optional<AccommodationDocument> document(UUID uid) throws IOException {
		var response = esClient.get(get -> get.index(INDEX).id(uid.toString()), AccommodationDocument.class);
		return response.found() ? Optional.ofNullable(response.source()) : Optional.empty();
	}

	private record Pause(CountDownLatch snapshotRead, CountDownLatch resume) {
	}
}
