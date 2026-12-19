package kr.kro.airbob.core.domain.commoncode;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * 공통 코드 관리(쓰기) 서비스
 * 운영자가 배포 없이 코드를 추가·수정
 * 쓰기가 커밋되면 이 서버의 그 그룹 공개 조회 캐시를 비움, 다른 서버는 캐시 만료(최대 1분) 뒤 반영
 */
@Service
@RequiredArgsConstructor
public class CommonCodeAdminService {

	private final CommonCodeReader commonCodeReader;
	private final CommonCodeWriter commonCodeWriter;
	private final CommonCodeCache commonCodeCache;

	@Transactional(readOnly = true)
	public List<CommonCodeGroupDetail> getGroups() {
		return commonCodeReader.readGroups().stream()
			.map(CommonCodeGroupDetail::from)
			.toList();
	}

	@Transactional
	public CommonCodeGroupDetail createGroup(NewCommonCodeGroup newGroup) {
		CommonCodeGroup group = commonCodeWriter.createGroup(newGroup);
		commonCodeCache.evictAfterCommit(group.getGroupCode());
		return CommonCodeGroupDetail.from(group);
	}

	@Transactional
	public CommonCodeGroupDetail updateGroup(String groupCode, CommonCodeGroupPatch patch) {
		CommonCodeGroup group = commonCodeReader.readGroupForUpdate(groupCode);
		group.updateDisplay(patch.groupName(), patch.description(), patch.active());
		commonCodeCache.evictAfterCommit(group.getGroupCode());
		return CommonCodeGroupDetail.from(group);
	}

	@Transactional(readOnly = true)
	public List<CommonCodeDetail> getAll(String groupCode) {
		requireGroupExists(groupCode);
		return commonCodeReader.readAllCodes(groupCode).stream()
			.map(CommonCodeDetail::from)
			.toList();
	}

	@Transactional
	public CommonCodeDetail create(String groupCode, NewCommonCode newCode) {
		requireGroupExists(groupCode);
		CommonCode commonCode = commonCodeWriter.createCode(groupCode, newCode);
		commonCodeCache.evictAfterCommit(groupCode);
		return CommonCodeDetail.from(commonCode);
	}

	@Transactional
	public CommonCodeDetail update(String groupCode, String code, CommonCodePatch patch) {
		requireGroupExists(groupCode);
		CommonCode commonCode = commonCodeReader.readCodeForUpdate(groupCode, code);
		commonCode.updateDisplay(patch.name(), patch.description(), patch.sortOrder(), patch.active());
		commonCodeCache.evictAfterCommit(groupCode);
		return CommonCodeDetail.from(commonCode);
	}

	private void requireGroupExists(String groupCode) {
		if (!commonCodeReader.existsGroup(groupCode)) {
			throw new CoreException(ErrorType.COMMON_CODE_GROUP_NOT_FOUND);
		}
	}
}
