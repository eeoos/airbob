package kr.kro.airbob.core.domain.commoncode.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import kr.kro.airbob.core.domain.commoncode.CommonCodeGroup;

public interface CommonCodeGroupRepository
	extends JpaRepository<CommonCodeGroup, String>, CommonCodeGroupRepositoryCustom {

	List<CommonCodeGroup> findAllByOrderByGroupCodeAsc();

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT g FROM CommonCodeGroup g WHERE g.groupCode = :groupCode")
	Optional<CommonCodeGroup> findByIdForUpdate(
		@Param("groupCode")
		String groupCode);

	@Lock(LockModeType.PESSIMISTIC_READ)
	@Query("SELECT g FROM CommonCodeGroup g WHERE g.groupCode = :groupCode")
	Optional<CommonCodeGroup> findByIdForShare(
		@Param("groupCode")
		String groupCode);
}
