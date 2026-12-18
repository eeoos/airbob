package kr.kro.airbob.core.domain.wishlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;
import kr.kro.airbob.testsupport.SharedContainers;

@ContainerDataJpaTest(showSql = false)
@ActiveProfiles("test")
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class,
	WishlistService.class, WishlistReader.class, WishlistWriter.class, MemberReader.class, AccommodationReader.class,
	CursorPageInfoCreator.class, CursorEncoder.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class WishlistMutationIntegrationTest {

	@Autowired
	WishlistService service;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	PlatformTransactionManager transactionManager;
	private long wishlistId;

	@BeforeEach
	void fixture() {
		for (String table : List.of("wishlist_accommodation", "wishlist", "accommodation", "address",
			"occupancy_policy", "member")) {
			jdbc.update("DELETE FROM " + table);
		}
		jdbc.update(
			"""
				INSERT INTO member (id, nickname, status, created_at, updated_at, email, password, role)
				VALUES (10, '여행자', 'ACTIVE', NOW(6), NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', 'MEMBER'), (20, '다른 여행자', 'ACTIVE', NOW(6), NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic-password-hash', 'MEMBER')
				""");
		// 게시 숙소마다 같은 ID의 주소·인원 정책 필수(숙소끼리 공유 불가)
		for (int id = 101; id <= 110; id++) {
			jdbc.update("""
				INSERT INTO address (id, country, city, district, updated_at, street, postal_code, latitude, longitude)
				VALUES (?, '대한민국', '서울', '마포구', NOW(6), '양화로', '04000', 37.5665, 126.978)
				""", id);
			jdbc.update("""
				INSERT INTO occupancy_policy (id, max_occupancy, infant_occupancy, pet_occupancy, updated_at)
				VALUES (?, 2, 0, 0, NOW(6))
				""", id);
			jdbc.update(
				"""
					INSERT INTO accommodation (id, member_id, name, thumbnail_url, accommodation_uid, status, base_price,
						check_in_time, check_out_time, created_at, updated_at, currency, description, type,
						time_zone_id, address_id, occupancy_policy_id)
					VALUES (?, 20, '테스트 숙소', CONCAT('/p', ?, '.jpg'), UUID_TO_BIN(UUID()), 'PUBLISHED', 100000,
						'15:00:00', '11:00:00', NOW(6), NOW(6), 'KRW', '설명', 'HOUSE', 'Asia/Seoul', ?, ?)
					""",
				id, id, id, id);
		}
		wishlistId = service.createWishlist("여름 여행", 10L);
	}

	@Test
	@DisplayName("남의 목록·연결, 없는 목록, 게시되지 않았거나 없는 숙소, 활성이 아닌 회원은 도메인 오류로 거절하고 집계를 바꾸지 않는다")
	void rejectsWrongOwnersMissingResourcesAndUnpublishedAccommodation() {
		long membershipId = add(101);
		assertThatThrownBy(() -> service.updateWishlist(wishlistId, "남의 목록", 20L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.WISHLIST_NOT_FOUND));
		assertThatThrownBy(() -> service.createWishlistAccommodation(wishlistId, 102L, 20L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.WISHLIST_NOT_FOUND));
		assertThatThrownBy(() -> service.updateWishlistAccommodation(membershipId, "남의 메모", 20L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.WISHLIST_ACCOMMODATION_NOT_FOUND));
		assertThatThrownBy(() -> service.deleteWishlistAccommodation(membershipId, 20L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.WISHLIST_ACCOMMODATION_NOT_FOUND));
		assertThatThrownBy(() -> service.updateWishlist(Long.MAX_VALUE, "없는 목록", 10L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.WISHLIST_NOT_FOUND));
		jdbc.update("UPDATE accommodation SET status = 'UNPUBLISHED' WHERE id = 102");
		assertThatThrownBy(() -> add(102)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_NOT_FOUND));
		assertThatThrownBy(() -> add(Long.MAX_VALUE)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_NOT_FOUND));
		jdbc.update("UPDATE member SET status = 'DORMANT' WHERE id = 10");
		assertThatThrownBy(() -> service.createWishlist("새 목록", 10L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.UNAUTHORIZED_ACCESS));
		assertAggregate();
	}

	@Test
	@DisplayName("남의 목록 변경은 그 목록 행을 잠그기 전에 거절해, 거절한 트랜잭션이 끝나기 전에도 주인이 바로 잠글 수 있다")
	void rejectsOthersBeforeLockingTheirList() throws Exception {
		try (var executor = Executors.newSingleThreadExecutor()) {
			new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
				assertThatThrownBy(() -> service.updateWishlist(wishlistId, "남의 목록", 20L))
					.isInstanceOfSatisfying(CoreException.class,
						exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.WISHLIST_NOT_FOUND));
				try {
					assertThat(executor.submit(() -> lockWithoutWaiting(wishlistId)).get(20, TimeUnit.SECONDS))
						.as("거절된 요청이 목록 행 잠금을 쥐고 있지 않음")
						.isTrue();
				} catch (Exception exception) {
					throw new AssertionError(exception);
				}
				transaction.setRollbackOnly();
			});
		}
	}

	@Test
	@DisplayName("서로 다른 새 목록에 첫 숙소를 동시에 넣어도 교착 없이 모두 저장된다")
	void addsFirstAccommodationsToDifferentNewListsConcurrently() throws Exception {
		for (int round = 0; round < 10; round++) {
			long accommodationId = 101L + round;
			long first = service.createWishlist("첫 목록 " + round, 10L);
			long second = service.createWishlist("둘째 목록 " + round, 20L);

			var outcomes = concurrently(List.of(
				() -> "added " + service.createWishlistAccommodation(first, accommodationId, 10L),
				() -> "added " + service.createWishlistAccommodation(second, accommodationId, 20L)));

			assertThat(outcomes).as("round %d", round).allMatch(outcome -> outcome.startsWith("added"));
		}
	}

	@Test
	@DisplayName("목록 잠금을 기다리는 동안 숙소가 게시 중단되면 잠금 뒤 최신 상태를 보고 404(A001)로 거절한다")
	void rechecksAccommodationAfterWaitingForTheListLock() throws Exception {
		try (var executor = Executors.newSingleThreadExecutor()) {
			Future<ErrorType> adding = new TransactionTemplate(transactionManager).execute(transaction -> {
				jdbc.queryForObject("SELECT id FROM wishlist WHERE id = ? FOR UPDATE", Long.class, wishlistId);
				Future<ErrorType> submitted = executor.submit(() -> {
					try {
						service.createWishlistAccommodation(wishlistId, 101L, 10L);
						return null;
					} catch (CoreException exception) {
						return exception.getErrorType();
					}
				});
				await().atMost(Duration.ofSeconds(10)).until(SharedContainers::hasLockWaits);
				jdbc.update("UPDATE accommodation SET status = 'UNPUBLISHED' WHERE id = 101");
				return submitted;
			});

			assertThat(adding.get(20, TimeUnit.SECONDS)).isEqualTo(ErrorType.ACCOMMODATION_NOT_FOUND);
		}
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist_accommodation", Long.class)).isZero();
	}

	@Test
	@DisplayName("같은 숙소를 동시에 여러 번 추가하면 하나만 성공하고 나머지는 409(W004)다")
	void concurrentDuplicateAddsHaveOneSuccessAndOnlyDomainConflicts() throws Exception {
		var outcomes = concurrently(Collections.nCopies(8, () -> {
			add(101);
			return "added";
		}));
		assertThat(outcomes).containsOnly("added", "W004");
		assertThat(outcomes.stream().filter("added"::equals)).hasSize(1);
		assertAggregate();
	}

	@Test
	@DisplayName("같은 연결을 동시에 여러 번 지우면 하나만 성공하고 나머지는 404(W003)이며 남은 숙소 수가 맞다")
	void concurrentDeletesHaveOneSuccessAndNoServerError() throws Exception {
		long membershipId = add(101);
		add(102);
		var outcomes = concurrently(Collections.nCopies(6, () -> {
			service.deleteWishlistAccommodation(membershipId, 10L);
			return "deleted";
		}));
		assertThat(outcomes).containsOnly("deleted", "W003");
		assertThat(outcomes.stream().filter("deleted"::equals)).hasSize(1);
		assertThat(summary().accommodationCount()).isEqualTo(1);
		assertAggregate();
	}

	@Test
	@DisplayName("이름 변경과 숙소 추가가 겹쳐도 숙소 수와 표지가 남은 연결과 맞다")
	void concurrentRenamesAndAddsDoNotOverwriteTheStoredCountOrRepresentative() throws Exception {
		List<Callable<String>> actions = new ArrayList<>();
		for (long id = 101; id <= 108; id++) {
			long accommodationId = id;
			actions.add(() -> {
				add(accommodationId);
				return "added";
			});
			actions.add(() -> {
				service.updateWishlist(wishlistId, "여행 " + accommodationId, 10L);
				return "renamed";
			});
		}
		assertThat(concurrently(actions)).containsOnly("added", "renamed");
		assertAggregate();
	}

	@Test
	@DisplayName("목록 삭제와 숙소 추가가 겹쳐도 지운 목록에 연결이 남지 않는다")
	void deletingTheWholeListRacingWithAddsLeavesNoOrphanMemberships() throws Exception {
		add(101);
		List<Callable<String>> actions = new ArrayList<>();
		for (long id = 102; id <= 108; id++) {
			long accommodationId = id;
			actions.add(() -> {
				add(accommodationId);
				return "added";
			});
		}
		actions.add(() -> {
			service.deleteWishlist(wishlistId, 10L);
			return "deleted";
		});
		assertThat(concurrently(actions)).contains("deleted")
			.allMatch(outcome -> List.of("added", "deleted", "W001").contains(outcome));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist_accommodation", Long.class)).isZero();
	}

	@Test
	@DisplayName("먼저 읽은 스냅샷이 있는 트랜잭션에서 연결을 지워도 다른 트랜잭션이 지운 연결이 표지로 돌아오지 않는다")
	void representativeReadAfterAnEarlierSnapshotDoesNotRestoreARemovedItem() throws Exception {
		long first = add(101);
		long second = add(102);
		try (var executor = Executors.newSingleThreadExecutor()) {
			new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
				assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist_accommodation", Long.class)).isEqualTo(2);
				try {
					executor.submit(() -> service.deleteWishlistAccommodation(first, 10L)).get(20, TimeUnit.SECONDS);
				} catch (Exception exception) {
					throw new AssertionError(exception);
				}
				service.deleteWishlistAccommodation(second, 10L);
			});
		}
		assertAggregate();
	}

	@Test
	@DisplayName("추가 뒤 롤백하면 연결이 남지 않고 숙소 수와 표지도 그대로다")
	void rollbackRestoresMembershipAndAggregateTogether() {
		assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
			add(101);
			throw new IllegalStateException("intentional rollback");
		})).isInstanceOf(IllegalStateException.class);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist_accommodation WHERE wishlist_id = ?",
			Long.class, wishlistId)).isZero();
		assertAggregate();
	}

	@Test
	@DisplayName("같은 이름의 목록 생성 두 건이 동시에 와도 둘 다 성공해 서로 다른 목록이 생긴다")
	void concurrentCreationsWithSameNameBothSucceed() throws Exception {
		var outcomes = concurrently(Collections.nCopies(2, () -> "created " + service.createWishlist("서울 여행", 10L)));

		assertThat(outcomes).allMatch(outcome -> outcome.startsWith("created ")).doesNotHaveDuplicates();
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist WHERE name = '서울 여행'", Long.class)).isEqualTo(2);
	}

	@Test
	@DisplayName("이름 변경과 목록 삭제가 겹쳐도 삭제된 목록이 되살아나지 않는다")
	void renameRacingWithDeleteKeepsTheListDeleted() throws Exception {
		var outcomes = concurrently(List.of(() -> {
			service.updateWishlist(wishlistId, "바꾼 이름", 10L);
			return "renamed";
		}, () -> {
			service.deleteWishlist(wishlistId, 10L);
			return "deleted";
		}));

		assertThat(outcomes).contains("deleted")
			.allMatch(outcome -> List.of("renamed", "deleted", "W001").contains(outcome));
		assertThat(jdbc.queryForObject("SELECT status FROM wishlist WHERE id = ?", String.class, wishlistId))
			.isEqualTo("DELETED");
		assertThatThrownBy(() -> service.updateWishlist(wishlistId, "다시", 10L)).isInstanceOfSatisfying(
			CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.WISHLIST_NOT_FOUND));
	}

	@Test
	@DisplayName("같은 목록을 동시에 여러 번 지우면 하나만 성공하고 나머지는 404(W001)다")
	void concurrentListDeletesHaveOneSuccess() throws Exception {
		add(101);

		var outcomes = concurrently(Collections.nCopies(6, () -> {
			service.deleteWishlist(wishlistId, 10L);
			return "deleted";
		}));

		assertThat(outcomes).containsOnly("deleted", "W001");
		assertThat(outcomes.stream().filter("deleted"::equals)).hasSize(1);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist_accommodation", Long.class)).isZero();
	}

	@Test
	@DisplayName("같은 숙소의 연결 삭제와 재추가가 겹쳐도 결과가 응답과 맞는다")
	void removeRacingWithReaddMatchesResponses() throws Exception {
		long membershipId = add(101);

		var outcomes = concurrently(List.of(() -> {
			service.deleteWishlistAccommodation(membershipId, 10L);
			return "deleted";
		}, () -> "added " + add(101)));

		assertThat(outcomes).contains("deleted");
		List<Long> remaining = jdbc.queryForList(
			"SELECT id FROM wishlist_accommodation WHERE wishlist_id = ? AND accommodation_id = 101", Long.class,
			wishlistId);
		if (outcomes.contains("W004")) {
			assertThat(remaining).isEmpty();
		} else {
			assertThat(remaining).hasSize(1).doesNotContain(membershipId);
		}
		assertAggregate();
	}

	@Test
	@DisplayName("메모 변경과 연결 삭제가 겹쳐도 삭제된 연결이 되살아나지 않는다")
	void memoRacingWithRemoveKeepsTheLinkRemoved() throws Exception {
		long membershipId = add(101);

		var outcomes = concurrently(List.of(() -> {
			service.updateWishlistAccommodation(membershipId, "창가", 10L);
			return "updated";
		}, () -> {
			service.deleteWishlistAccommodation(membershipId, 10L);
			return "deleted";
		}));

		assertThat(outcomes).contains("deleted")
			.allMatch(outcome -> List.of("updated", "deleted", "W003").contains(outcome));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist_accommodation WHERE id = ?", Long.class,
			membershipId)).isZero();
	}

	@Test
	@DisplayName("메모 변경과 연결이 속한 목록의 삭제가 겹쳐도 연결이 되살아나지 않는다")
	void memoRacingWithListDeleteKeepsTheLinkRemoved() throws Exception {
		long membershipId = add(101);

		var outcomes = concurrently(List.of(() -> {
			service.updateWishlistAccommodation(membershipId, "창가", 10L);
			return "updated";
		}, () -> {
			service.deleteWishlist(wishlistId, 10L);
			return "deleted";
		}));

		assertThat(outcomes).contains("deleted")
			.allMatch(outcome -> List.of("updated", "deleted", "W003").contains(outcome));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist_accommodation", Long.class)).isZero();
	}

	@Test
	@DisplayName("대표 삭제와 새 숙소 추가가 겹쳐도 표지는 남은 숙소 중 최신이다")
	void representativeRemoveRacingWithAddKeepsTheLatest() throws Exception {
		add(101);
		long representative = add(102);

		var outcomes = concurrently(List.of(() -> {
			service.deleteWishlistAccommodation(representative, 10L);
			return "deleted";
		}, () -> {
			add(103);
			return "added";
		}));

		assertThat(outcomes).containsExactly("deleted", "added");
		assertThat(jdbc.queryForList("SELECT accommodation_id FROM wishlist_accommodation WHERE wishlist_id = ?",
			Long.class, wishlistId)).containsExactlyInAnyOrder(101L, 103L);
		assertThat(summary().thumbnailImageUrl()).isEqualTo("/p103.jpg");
		assertAggregate();
	}

	@Test
	@DisplayName("대표를 포함한 두 연결을 동시에 지워도 표지와 숙소 수가 남은 숙소와 맞다")
	void removingRepresentativeAndAnotherKeepsTheSurvivor() throws Exception {
		add(101);
		long second = add(102);
		long representative = add(103);

		concurrently(List.of(() -> {
			service.deleteWishlistAccommodation(representative, 10L);
			return "deleted";
		}, () -> {
			service.deleteWishlistAccommodation(second, 10L);
			return "deleted";
		}));

		assertThat(summary().thumbnailImageUrl()).isEqualTo("/p101.jpg");
		assertThat(summary().accommodationCount()).isEqualTo(1);
	}

	private long add(long accommodationId) {
		return service.createWishlistAccommodation(wishlistId, accommodationId, 10L);
	}

	private WishlistSummary summary() {
		return service.getWishlists(CursorRequest.CursorPageRequest.builder().size(20).build(), 10L, null)
			.wishlists().stream()
			.filter(item -> item.id().equals(wishlistId))
			.findFirst()
			.orElseThrow();
	}

	/** 목록 조회의 숙소 수·표지가 실제 남은 연결(게시된 숙소, 최신, 사진 있음)과 맞음 */
	private void assertAggregate() {
		long actualCount = jdbc.queryForObject("""
			SELECT COUNT(*) FROM wishlist_accommodation wa JOIN accommodation a ON a.id = wa.accommodation_id
			WHERE wa.wishlist_id = ? AND a.status = 'PUBLISHED'
			""", Long.class, wishlistId);
		var latest = jdbc.queryForList("""
			SELECT a.thumbnail_url FROM wishlist_accommodation wa JOIN accommodation a ON a.id = wa.accommodation_id
			WHERE wa.wishlist_id = ? AND a.status = 'PUBLISHED' AND a.thumbnail_url IS NOT NULL
			ORDER BY wa.created_at DESC, wa.id DESC LIMIT 1
			""", String.class, wishlistId);
		WishlistSummary summary = summary();
		assertThat(summary.accommodationCount().longValue()).isEqualTo(actualCount);
		assertThat(summary.thumbnailImageUrl()).isEqualTo(latest.isEmpty() ? null : latest.getFirst());
	}

	private List<String> concurrently(List<Callable<String>> actions) throws Exception {
		var ready = new CountDownLatch(actions.size());
		var start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(actions.size())) {
			var futures = actions.stream().map(action -> executor.submit(() -> {
				ready.countDown();
				if (!start.await(10, TimeUnit.SECONDS))
					throw new AssertionError("start timeout");
				try {
					return action.call();
				} catch (CoreException exception) {
					return exception.getErrorType().getCode().name();
				} catch (Exception exception) {
					return exception.getClass().getSimpleName();
				}
			})).toList();
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			List<String> outcomes = new ArrayList<>();
			for (var future : futures)
				outcomes.add(future.get(30, TimeUnit.SECONDS));
			return outcomes;
		}
	}

	private boolean lockWithoutWaiting(long id) {
		return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(transaction -> {
			try {
				jdbc.queryForObject("SELECT id FROM wishlist WHERE id = ? FOR UPDATE NOWAIT", Long.class, id);
				return true;
			} catch (DataAccessException exception) {
				return false;
			}
		}));
	}
}
