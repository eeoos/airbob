package kr.kro.airbob.core.domain.commoncode;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionOperations;

import com.github.benmanes.caffeine.cache.Ticker;

import kr.kro.airbob.core.domain.commoncode.repository.CommonCodeGroupRepository;
import kr.kro.airbob.core.domain.commoncode.repository.CommonCodeRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("공통 코드 Reader 단위 테스트")
class CommonCodeReaderTest {

	@Mock
	private CommonCodeGroupRepository groupRepository;

	@Mock
	private CommonCodeRepository commonCodeRepository;

	private CommonCodeCache commonCodeCache;
	private CommonCodeReader commonCodeReader;
	private TestTicker ticker;

	@BeforeEach
	void setUp() {
		ticker = new TestTicker();
		commonCodeCache = CommonCodeCache.withTicker(groupRepository, commonCodeRepository,
			TransactionOperations.withoutTransaction(), ticker);
		commonCodeReader = new CommonCodeReader(groupRepository, commonCodeRepository, commonCodeCache);
	}

	@Test
	@DisplayName("DB에 등록된 활성 그룹은 고정 상수 없이 조회한다")
	void loadDbDefinedGroup() {
		givenGroup("PAYMENT_METHOD", true);
		givenActiveCodes("PAYMENT_METHOD", code("PAYMENT_METHOD", "CARD"));

		assertThat(commonCodeReader.readActiveCodes("PAYMENT_METHOD"))
			.extracting(CommonCodeDetail::code)
			.containsExactly("CARD");
	}

	@Test
	@DisplayName("없는 그룹은 캐시하지 않아 다시 조회하면 DB를 다시 읽는다")
	void doesNotCacheMissingGroup() {
		given(groupRepository.findById("NOT_A_GROUP")).willReturn(Optional.empty());

		assertGroupNotFound("NOT_A_GROUP");
		assertGroupNotFound("NOT_A_GROUP");

		then(groupRepository).should(times(2)).findById("NOT_A_GROUP");
		then(commonCodeRepository).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("없던 그룹이 생기면 다음 조회부터 바로 보인다")
	void showsGroupCreatedAfterMissingLookup() {
		given(groupRepository.findById("NEW_GROUP"))
			.willReturn(Optional.empty())
			.willReturn(Optional.of(group("NEW_GROUP", true)));
		givenActiveCodes("NEW_GROUP", code("NEW_GROUP", "NEW_CODE"));

		assertGroupNotFound("NEW_GROUP");

		assertThat(commonCodeReader.readActiveCodes("NEW_GROUP"))
			.extracting(CommonCodeDetail::code)
			.containsExactly("NEW_CODE");
	}

	@Test
	@DisplayName("비활성 그룹은 공개 조회에서 없는 그룹과 같은 404(CC001)이고, 그 결과는 캐시한다")
	void treatsInactiveGroupAsNotFound() {
		givenGroup("INACTIVE_GROUP", false);

		assertGroupNotFound("INACTIVE_GROUP");
		assertGroupNotFound("INACTIVE_GROUP");

		then(groupRepository).should(times(1)).findById("INACTIVE_GROUP");
		then(commonCodeRepository).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("코드 검증은 그룹이 없거나 비활성이면 예외 없이 거절한다")
	void rejectsCodeOfMissingOrInactiveGroupWithoutThrowing() {
		given(groupRepository.findById("MISSING_GROUP")).willReturn(Optional.empty());
		givenGroup("INACTIVE_GROUP", false);

		assertThat(commonCodeReader.isValidCode("MISSING_GROUP", "WIFI")).isFalse();
		assertThat(commonCodeReader.isValidCode("INACTIVE_GROUP", "WIFI")).isFalse();
	}

	@Test
	@DisplayName("있는 그룹의 결과는 적재한 때부터 1분 동안 쓰고, 그 사이 읽어도 만료가 늘지 않는다")
	void expiresOneMinuteAfterLoadEvenIfRead() {
		givenGroup("TTL_GROUP", true);
		given(commonCodeRepository.findByGroupCodeAndActiveTrueOrderBySortOrderAscCodeAsc("TTL_GROUP"))
			.willReturn(List.of(code("TTL_GROUP", "OLD_CODE")))
			.willReturn(List.of(code("TTL_GROUP", "NEW_CODE")));

		assertThat(commonCodeReader.readActiveCodes("TTL_GROUP")).extracting(CommonCodeDetail::code)
			.containsExactly("OLD_CODE");
		ticker.advance(Duration.ofSeconds(30));
		assertThat(commonCodeReader.readActiveCodes("TTL_GROUP")).extracting(CommonCodeDetail::code)
			.containsExactly("OLD_CODE");
		ticker.advance(Duration.ofSeconds(29));
		assertThat(commonCodeReader.readActiveCodes("TTL_GROUP")).extracting(CommonCodeDetail::code)
			.containsExactly("OLD_CODE");

		ticker.advance(Duration.ofSeconds(2));
		assertThat(commonCodeReader.readActiveCodes("TTL_GROUP")).extracting(CommonCodeDetail::code)
			.containsExactly("NEW_CODE");
		then(groupRepository).should(times(2)).findById("TTL_GROUP");
	}

	@Test
	@DisplayName("트랜잭션 밖에서 그룹 캐시 비우기를 부르면 바로 비워 다음 조회가 DB를 다시 읽는다")
	void evictsRightAwayWithoutTransaction() {
		givenGroup("EVICT_GROUP", true);
		given(commonCodeRepository.findByGroupCodeAndActiveTrueOrderBySortOrderAscCodeAsc("EVICT_GROUP"))
			.willReturn(List.of(code("EVICT_GROUP", "OLD_CODE")))
			.willReturn(List.of(code("EVICT_GROUP", "NEW_CODE")));
		commonCodeReader.readActiveCodes("EVICT_GROUP");

		commonCodeCache.evictAfterCommit("EVICT_GROUP");

		assertThat(commonCodeReader.readActiveCodes("EVICT_GROUP")).extracting(CommonCodeDetail::code)
			.containsExactly("NEW_CODE");
	}

	@Test
	@DisplayName("적재 중에 같은 그룹 비우기가 겹치면 적재가 끝나길 기다린 뒤 지워, 옛 값이 남지 않고 다음 조회가 DB를 다시 읽는다")
	void evictsAfterTheOverlappingLoadFinishes() throws Exception {
		CountDownLatch loading = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		given(groupRepository.findById("RACE_GROUP"))
			.willAnswer(invocation -> {
				loading.countDown();
				assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
				return Optional.of(group("RACE_GROUP", true));
			})
			.willReturn(Optional.of(group("RACE_GROUP", true)));
		given(commonCodeRepository.findByGroupCodeAndActiveTrueOrderBySortOrderAscCodeAsc("RACE_GROUP"))
			.willReturn(List.of(code("RACE_GROUP", "OLD_CODE")))
			.willReturn(List.of(code("RACE_GROUP", "NEW_CODE")));
		CompletableFuture<List<CommonCodeDetail>> staleLoad = CompletableFuture.supplyAsync(
			() -> commonCodeReader.readActiveCodes("RACE_GROUP"));
		assertThat(loading.await(5, TimeUnit.SECONDS)).isTrue();

		Thread eviction = new Thread(() -> commonCodeCache.evictAfterCommit("RACE_GROUP"));
		eviction.start();
		await().atMost(Duration.ofSeconds(5)).until(() -> eviction.getState() == Thread.State.BLOCKED
			|| eviction.getState() == Thread.State.WAITING);
		release.countDown();
		eviction.join(TimeUnit.SECONDS.toMillis(5));

		assertThat(eviction.isAlive()).isFalse();
		assertThat(staleLoad.get(5, TimeUnit.SECONDS)).extracting(CommonCodeDetail::code)
			.containsExactly("OLD_CODE");
		assertThat(commonCodeReader.readActiveCodes("RACE_GROUP")).extracting(CommonCodeDetail::code)
			.containsExactly("NEW_CODE");
	}

	@Test
	@DisplayName("저장 직전 재검사는 캐시 없이 DB를 읽어 활성 그룹의 활성 코드만 돌려준다")
	void readsOnlyActiveCodesOfActiveGroupForShare() {
		given(groupRepository.findByIdForShare("SHARE_GROUP")).willReturn(Optional.of(group("SHARE_GROUP", true)));
		CommonCode inactive = CommonCode.builder()
			.groupCode("SHARE_GROUP")
			.code("INACTIVE_CODE")
			.name("코드")
			.sortOrder(1)
			.active(false)
			.build();
		given(
			commonCodeRepository.findAllByIdForShare("SHARE_GROUP", List.of("ACTIVE_CODE", "INACTIVE_CODE", "NO_CODE")))
			.willReturn(List.of(code("SHARE_GROUP", "ACTIVE_CODE"), inactive));

		assertThat(commonCodeReader.readActiveCodesForShare("SHARE_GROUP",
			List.of("ACTIVE_CODE", "INACTIVE_CODE", "NO_CODE"))).containsExactly("ACTIVE_CODE");
		then(groupRepository).should(never()).findById(any());
	}

	@Test
	@DisplayName("저장 직전 재검사는 그룹이 없거나 비활성이면 코드를 읽지 않고 빈 집합이다")
	void readsNoCodesForShareWhenGroupIsMissingOrInactive() {
		given(groupRepository.findByIdForShare("INACTIVE_GROUP"))
			.willReturn(Optional.of(group("INACTIVE_GROUP", false)));

		assertThat(commonCodeReader.readActiveCodesForShare("INACTIVE_GROUP", List.of("CODE"))).isEmpty();
		assertThat(commonCodeReader.readActiveCodesForShare("MISSING_GROUP", List.of("CODE"))).isEmpty();
		then(commonCodeRepository).shouldHaveNoInteractions();
	}

	private void givenGroup(String groupCode, boolean active) {
		given(groupRepository.findById(groupCode)).willReturn(Optional.of(group(groupCode, active)));
	}

	private void givenActiveCodes(String groupCode, CommonCode... codes) {
		given(commonCodeRepository.findByGroupCodeAndActiveTrueOrderBySortOrderAscCodeAsc(groupCode))
			.willReturn(List.of(codes));
	}

	private void assertGroupNotFound(String groupCode) {
		assertThatThrownBy(() -> commonCodeReader.readActiveCodes(groupCode))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));
	}

	private static CommonCodeGroup group(String groupCode, boolean active) {
		return CommonCodeGroup.builder()
			.groupCode(groupCode)
			.groupName("그룹")
			.active(active)
			.build();
	}

	private static CommonCode code(String groupCode, String code) {
		return CommonCode.builder()
			.groupCode(groupCode)
			.code(code)
			.name("코드")
			.sortOrder(1)
			.active(true)
			.build();
	}

	private static class TestTicker implements Ticker {

		private final AtomicLong nanos = new AtomicLong();

		@Override
		public long read() {
			return nanos.get();
		}

		private void advance(Duration duration) {
			nanos.addAndGet(duration.toNanos());
		}
	}
}
