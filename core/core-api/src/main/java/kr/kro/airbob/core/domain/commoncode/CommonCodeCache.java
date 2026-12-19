package kr.kro.airbob.core.domain.commoncode;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.github.benmanes.caffeine.cache.Ticker;

import kr.kro.airbob.core.domain.commoncode.repository.CommonCodeGroupRepository;
import kr.kro.airbob.core.domain.commoncode.repository.CommonCodeRepository;

/**
 * 공개 조회와 트랜잭션 밖 코드 검증용 그룹 단위 로컬 캐시(Caffeine)
 * 적재 뒤 1분 만료, 조회로 늘어나지 않음
 * 적재는 읽기 전용 새 트랜잭션(새 커넥션)에서 커밋된 값만 읽음
 * 트랜잭션 안에서 부르면 커넥션 두 개를 쥐어 풀이 고갈될 수 있어 트랜잭션 안 검사는 DB 공유 잠금 조회 사용
 * 없는 그룹은 캐시하지 않아 생성이 바로 보임
 * 관리자 변경은 커밋 뒤 이 서버의 그 그룹을 비움, 다른 서버는 적재 뒤 최대 1분 동안 옛 결과
 */
@Component
public class CommonCodeCache {

	private static final Duration TTL = Duration.ofMinutes(1);

	private final LoadingCache<String, GroupCodes> cache;

	@Autowired
	public CommonCodeCache(
		CommonCodeGroupRepository groupRepository,
		CommonCodeRepository commonCodeRepository,
		PlatformTransactionManager transactionManager) {
		this(groupRepository, commonCodeRepository, loadTransaction(transactionManager), Ticker.systemTicker());
	}

	static CommonCodeCache withTicker(
		CommonCodeGroupRepository groupRepository,
		CommonCodeRepository commonCodeRepository,
		TransactionOperations loadTransaction,
		Ticker ticker) {
		return new CommonCodeCache(groupRepository, commonCodeRepository, loadTransaction, ticker);
	}

	private CommonCodeCache(
		CommonCodeGroupRepository groupRepository,
		CommonCodeRepository commonCodeRepository,
		TransactionOperations loadTransaction,
		Ticker ticker) {
		this.cache = Caffeine.newBuilder()
			.maximumSize(100)
			.expireAfterWrite(TTL)
			.ticker(ticker)
			.build(groupCode -> loadTransaction.execute(
				status -> load(groupRepository, commonCodeRepository, groupCode)));
	}

	private static TransactionOperations loadTransaction(PlatformTransactionManager transactionManager) {
		TransactionTemplate template = new TransactionTemplate(transactionManager);
		template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		template.setReadOnly(true);
		return template;
	}

	/**
	 * 캐시에 담을 그룹의 공개 상태
	 * 없는 그룹은 null(Caffeine은 null 적재를 캐시하지 않음)
	 */
	private static GroupCodes load(
		CommonCodeGroupRepository groupRepository,
		CommonCodeRepository commonCodeRepository,
		String groupCode) {
		Optional<CommonCodeGroup> group = groupRepository.findById(groupCode);
		if (group.isEmpty()) {
			return null;
		}
		if (!group.get().isActive()) {
			return GroupCodes.INACTIVE;
		}
		return GroupCodes.active(commonCodeRepository
			.findByGroupCodeAndActiveTrueOrderBySortOrderAscCodeAsc(groupCode)
			.stream()
			.map(CommonCodeDetail::from)
			.toList());
	}

	/** 그룹의 공개 상태, 없는 그룹은 빈 값 */
	Optional<GroupCodes> find(String groupCode) {
		return groupCode == null ? Optional.empty() : Optional.ofNullable(cache.get(groupCode));
	}

	/**
	 * 지금 트랜잭션이 커밋된 뒤 이 서버의 그룹 캐시 비우기, 트랜잭션 밖이면 바로 비움
	 * 커밋 전에 다시 적재된 옛 값도 지움
	 * 같은 키를 적재하는 중이면 Caffeine이 적재가 끝나길 기다린 뒤 지움
	 */
	void evictAfterCommit(String groupCode) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			cache.invalidate(groupCode);
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				cache.invalidate(groupCode);
			}
		});
	}

	/** 그룹 활성 여부와 활성 코드 목록(비활성 그룹은 빈 목록) */
	record GroupCodes(boolean active, List<CommonCodeDetail> codes) {

		private static final GroupCodes INACTIVE = new GroupCodes(false, List.of());

		private static GroupCodes active(List<CommonCodeDetail> codes) {
			return new GroupCodes(true, List.copyOf(codes));
		}
	}
}
