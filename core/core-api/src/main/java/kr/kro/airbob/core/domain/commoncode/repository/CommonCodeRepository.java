package kr.kro.airbob.core.domain.commoncode.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import kr.kro.airbob.core.domain.commoncode.CommonCode;
import kr.kro.airbob.core.domain.commoncode.CommonCodeId;

public interface CommonCodeRepository
	extends JpaRepository<CommonCode, CommonCodeId>, CommonCodeRepositoryCustom {

	/**
	 * 활성 그룹 전제의 활성 공통 코드, sortOrder 오름차순·같으면 code의 글자 코드 순서
	 * 그룹 자체의 활성 여부는 CommonCodeCache 적재에서 확인
	 */
	List<CommonCode> findByGroupCodeAndActiveTrueOrderBySortOrderAscCodeAsc(String groupCode);

	// 관리자용 비활성 포함 전체, sortOrder 오름차순·같으면 code의 글자 코드 순서
	List<CommonCode> findByGroupCodeOrderBySortOrderAscCodeAsc(String groupCode);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT c FROM CommonCode c WHERE c.groupCode = :groupCode AND c.code = :code")
	Optional<CommonCode> findByIdForUpdate(
		@Param("groupCode")
		String groupCode,
		@Param("code")
		String code);

	@Lock(LockModeType.PESSIMISTIC_READ)
	@Query("SELECT c FROM CommonCode c WHERE c.groupCode = :groupCode AND c.code IN :codes")
	List<CommonCode> findAllByIdForShare(
		@Param("groupCode")
		String groupCode,
		@Param("codes")
		Collection<String> codes);
}
