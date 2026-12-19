package kr.kro.airbob.core.domain.commoncode;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.commoncode.repository.CommonCodeGroupRepository;
import kr.kro.airbob.core.domain.commoncode.repository.CommonCodeRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * 공통 코드 조회 구현 컴포넌트
 * 다른 도메인도 코드 검증에 이 Reader를 사용
 * 공개 조회와 트랜잭션 밖 코드 검증은 그룹 캐시(CommonCodeCache)
 * 저장 직전 재검사, 관리자 조회와 수정 대상 조회는 DB
 */
@Component
@RequiredArgsConstructor
public class CommonCodeReader {

	private final CommonCodeGroupRepository groupRepository;
	private final CommonCodeRepository commonCodeRepository;
	private final CommonCodeCache commonCodeCache;

	/**
	 * 활성 그룹의 활성 코드 목록(셀렉트 박스용)
	 * 없거나 비활성인 그룹은 CC001
	 */
	public List<CommonCodeDetail> readActiveCodes(String groupCode) {
		return commonCodeCache.find(groupCode)
			.filter(CommonCodeCache.GroupCodes::active)
			.map(CommonCodeCache.GroupCodes::codes)
			.orElseThrow(() -> new CoreException(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));
	}

	/**
	 * 원본 테이블 저장 전 정합성 검증용, 트랜잭션 밖의 빠른 첫 검사
	 * 코드를 참조하는 테이블은 외래 키 없이 이 검증과 저장 직전 재검사(readActiveCodesForShare)로 활성 그룹의 활성 코드만 통과
	 * 그룹이 없거나 비활성이어도 예외 없이 false
	 * 캐시 적재가 새 커넥션을 쓰므로 트랜잭션 안에서는 부르지 않음
	 */
	public boolean isValidCode(String groupCode, String code) {
		return code != null && commonCodeCache.find(groupCode)
			.filter(CommonCodeCache.GroupCodes::active)
			.map(group -> group.codes().stream().anyMatch(commonCode -> commonCode.code().equals(code)))
			.orElse(false);
	}

	/**
	 * 저장 직전 재검사용, 캐시 없이 그룹과 코드 행을 공유 잠금으로 읽은 활성 코드
	 * codes 가운데 활성 그룹의 활성 코드만, 그룹이 없거나 비활성이면 빈 집합
	 * 관리자 수정(쓰기 잠금)과 겹치면 먼저 잠근 쪽이 끝날 때까지 다른 쪽이 기다림
	 * 이 조회가 먼저면 부른 트랜잭션이 끝날 때까지 그 그룹·코드의 비활성화가 기다림
	 * 잠금 순서는 그룹 행 다음 코드 행
	 */
	public Set<String> readActiveCodesForShare(String groupCode, Collection<String> codes) {
		if (codes.isEmpty() || !groupRepository.findByIdForShare(groupCode)
			.map(CommonCodeGroup::isActive)
			.orElse(false)) {
			return Set.of();
		}
		return commonCodeRepository.findAllByIdForShare(groupCode, codes).stream()
			.filter(CommonCode::isActive)
			.map(CommonCode::getCode)
			.collect(Collectors.toUnmodifiableSet());
	}

	/** 관리자용 전체 그룹, 그룹 코드의 글자 코드 순서 */
	public List<CommonCodeGroup> readGroups() {
		return groupRepository.findAllByOrderByGroupCodeAsc();
	}

	/** 관리자 수정 대상 그룹, 행을 잠가 겹친 수정이 앞 커밋을 기다림 */
	public CommonCodeGroup readGroupForUpdate(String groupCode) {
		return groupRepository.findByIdForUpdate(CommonCodeGroup.normalizeGroupCode(groupCode))
			.orElseThrow(() -> new CoreException(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));
	}

	public boolean existsGroup(String groupCode) {
		return groupRepository.existsById(groupCode);
	}

	/** 관리자용 비활성 포함 전체 코드, sortOrder 오름차순·같으면 code의 글자 코드 순서 */
	public List<CommonCode> readAllCodes(String groupCode) {
		return commonCodeRepository.findByGroupCodeOrderBySortOrderAscCodeAsc(groupCode);
	}

	/** 관리자 수정 대상 코드, 행을 잠가 겹친 수정이 앞 커밋을 기다림 */
	public CommonCode readCodeForUpdate(String groupCode, String code) {
		return commonCodeRepository.findByIdForUpdate(groupCode, CommonCode.normalizeCode(code))
			.orElseThrow(() -> new CoreException(ErrorType.COMMON_CODE_NOT_FOUND));
	}
}
