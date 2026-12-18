package kr.kro.airbob.core.domain.accommodation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;

import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.SharedContainers;

@SpringBootTest(properties = {
	"spring.cloud.aws.s3.enabled=false",
	"accommodation.detail-cache.enabled=false"
})
@ActiveProfiles("test")
@DisplayName("숙소 관리 요청의 소유 확인과 숙소 행 잠금 MySQL 계약")
@MockElasticsearchAndS3
class AccommodationOwnershipLockIntegrationTest extends ContainerContextTest {

	@Autowired
	private AccommodationCommandService commandService;

	@Autowired
	private AccommodationRepository accommodationRepository;

	@Autowired
	private MemberRepository memberRepository;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private JdbcTemplate jdbc;

	@MockitoSpyBean
	private AccommodationReader accommodationReader;

	@Test
	@DisplayName("다른 호스트의 숙소 관리 요청은 숙소 행을 잠그기 전에 거절해, 거절한 트랜잭션이 끝나기 전에도 체크아웃의 공유 잠금이 바로 잡힌다")
	void rejectsOtherHostBeforeLockingAccommodation() throws Exception {
		long accommodationId = createAccommodation(createMember("lock-host"));
		long otherHostId = createMember("other-host");

		try (var executor = Executors.newSingleThreadExecutor()) {
			new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
				assertThatThrownBy(() -> commandService.deleteAccommodation(accommodationId, otherHostId))
					.isInstanceOfSatisfying(CoreException.class,
						exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_NOT_FOUND));
				try {
					assertThat(executor.submit(() -> lockForShareWithoutWaiting(accommodationId))
						.get(20, TimeUnit.SECONDS))
						.as("거절된 요청이 숙소 행 잠금을 쥐고 있지 않음")
						.isTrue();
				} catch (Exception exception) {
					throw new AssertionError(exception);
				}
				transaction.setRollbackOnly();
			});
		}
	}

	@Test
	@DisplayName("체크아웃이 숙소 공유 잠금을 쥐고 미래 예약을 넣는 동안 주인의 체크인 시각 변경은 기다렸다가, 그 예약을 보고 409(A011)로 거절한다")
	void rejectsOwnerChangeAfterReservationCommittedWhileWaiting() throws Exception {
		long hostId = createMember("lock-host");
		long guestId = createMember("lock-guest");
		long accommodationId = createAccommodation(hostId);
		AccommodationUpdate checkInChange = new AccommodationUpdate(
			new AccommodationPatch(null, null, null, null, null, LocalTime.of(16, 0), null), null, null, null);

		try (var executor = Executors.newSingleThreadExecutor()) {
			Future<ErrorType> changing = new TransactionTemplate(transactionManager).execute(transaction -> {
				jdbc.queryForObject("SELECT id FROM accommodation WHERE id = ? FOR SHARE", Long.class, accommodationId);
				Future<ErrorType> submitted = executor.submit(() -> {
					try {
						commandService.updateAccommodation(accommodationId, checkInChange, hostId);
						return null;
					} catch (CoreException exception) {
						return exception.getErrorType();
					}
				});
				await().atMost(Duration.ofSeconds(10)).until(SharedContainers::hasLockWaits);
				insertFutureReservation(accommodationId, guestId);
				return submitted;
			});

			assertThat(changing.get(20, TimeUnit.SECONDS))
				.isEqualTo(ErrorType.ACCOMMODATION_SCHEDULE_CHANGE_BLOCKED_BY_RESERVATION);
		}
	}

	@Test
	@DisplayName("체크아웃이 숙소 공유 잠금을 쥐고 미래 예약을 넣는 동안 주인의 삭제는 기다렸다가, 그 예약을 보고 409(A010)로 거절한다")
	void rejectsDeletionAfterReservationCommittedWhileWaiting() throws Exception {
		long hostId = createMember("lock-host");
		long guestId = createMember("lock-guest");
		long accommodationId = createAccommodation(hostId);

		try (var executor = Executors.newSingleThreadExecutor()) {
			Future<ErrorType> deleting = new TransactionTemplate(transactionManager).execute(transaction -> {
				jdbc.queryForObject("SELECT id FROM accommodation WHERE id = ? FOR SHARE", Long.class, accommodationId);
				Future<ErrorType> submitted = executor.submit(() -> {
					try {
						commandService.deleteAccommodation(accommodationId, hostId);
						return null;
					} catch (CoreException exception) {
						return exception.getErrorType();
					}
				});
				await().atMost(Duration.ofSeconds(10)).until(SharedContainers::hasLockWaits);
				insertFutureReservation(accommodationId, guestId);
				return submitted;
			});

			assertThat(deleting.get(20, TimeUnit.SECONDS))
				.isEqualTo(ErrorType.ACCOMMODATION_DELETION_BLOCKED_BY_RESERVATION);
		}
		assertThat(jdbc.queryForObject("SELECT status FROM accommodation WHERE id = ?", String.class, accommodationId))
			.isEqualTo("DRAFT");
	}

	@Test
	@DisplayName("삭제가 숙소 행을 잠근 동안 체크아웃의 공유 잠금은 바로 실패해, 삭제된 숙소에 예약이 생기지 않는다")
	void refusesCheckoutLockWhileDeleting() {
		long hostId = createMember("lock-host");
		long accommodationId = createAccommodation(hostId);
		List<Boolean> checkoutLocked = new ArrayList<>();
		willAnswer(invocation -> {
			Object locked = invocation.callRealMethod();
			checkoutLocked.add(CompletableFuture.supplyAsync(() -> lockForShareWithoutWaiting(accommodationId))
				.get(10, TimeUnit.SECONDS));
			return locked;
		}).given(AopTestUtils.<AccommodationReader>getTargetObject(accommodationReader))
			.readOwnedForUpdate(any(), any());

		commandService.deleteAccommodation(accommodationId, hostId);

		assertThat(checkoutLocked).containsExactly(false);
		assertThat(jdbc.queryForObject("SELECT status FROM accommodation WHERE id = ?", String.class, accommodationId))
			.isEqualTo("DELETED");
	}

	private void insertFutureReservation(long accommodationId, long guestId) {
		jdbc.update("""
			INSERT INTO reservation (reservation_uid, reservation_code, accommodation_id, guest_id,
				check_in_date, check_out_date, check_in_at, check_out_at, time_zone_id,
				guest_count, total_price, discount_amount, currency, status, expires_at, created_at, updated_at)
			VALUES (UUID_TO_BIN(?), ?, ?, ?, '2099-01-08', '2099-01-10',
				'2099-01-08 06:00:00', '2099-01-10 02:00:00', 'Asia/Seoul', 2, 200000, 0, 'KRW', 'CONFIRMED',
				'2099-01-01 00:00:00', NOW(6), NOW(6))
			""", UUID.randomUUID().toString(), UUID.randomUUID().toString().substring(0, 10), accommodationId,
			guestId);
	}

	private boolean lockForShareWithoutWaiting(long accommodationId) {
		return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(transaction -> {
			try {
				jdbc.queryForObject("SELECT id FROM accommodation WHERE id = ? FOR SHARE NOWAIT", Long.class,
					accommodationId);
				return true;
			} catch (DataAccessException exception) {
				return false;
			}
		}));
	}

	private long createAccommodation(long hostId) {
		return new TransactionTemplate(transactionManager).execute(status -> accommodationRepository
			.save(Accommodation.createAccommodation(memberRepository.findById(hostId).orElseThrow())).getId());
	}

	private long createMember(String nickname) {
		return new TransactionTemplate(transactionManager).execute(status -> memberRepository.save(Member.builder()
			.email(UUID.randomUUID() + "@example.test").nickname(nickname).password("synthetic-password-hash").build())
			.getId());
	}
}
