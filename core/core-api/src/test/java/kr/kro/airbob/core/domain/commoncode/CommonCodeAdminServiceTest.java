package kr.kro.airbob.core.domain.commoncode;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.*;

import java.util.Locale;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionOperations;

import com.github.benmanes.caffeine.cache.Ticker;

import kr.kro.airbob.core.domain.commoncode.repository.CommonCodeGroupRepository;
import kr.kro.airbob.core.domain.commoncode.repository.CommonCodeRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("공통 코드 관리 서비스 단위 테스트")
class CommonCodeAdminServiceTest {

	@Mock
	private CommonCodeGroupRepository groupRepository;
	@Mock
	private CommonCodeRepository commonCodeRepository;
	private CommonCodeAdminService adminService;

	@BeforeEach
	void setUp() {
		CommonCodeCache cache = CommonCodeCache.withTicker(groupRepository, commonCodeRepository,
			TransactionOperations.withoutTransaction(), Ticker.systemTicker());
		adminService = new CommonCodeAdminService(new CommonCodeReader(groupRepository, commonCodeRepository, cache),
			new CommonCodeWriter(groupRepository, commonCodeRepository), cache);
	}

	@Test
	@DisplayName("그룹 INSERT 중 중복 키가 발생하면 CC004 예외로 변환한다")
	void translateDuplicateKeyOnCreateGroup() {
		given(groupRepository.existsById("RACE_GROUP")).willReturn(false);
		DataIntegrityViolationException duplicateKey = new DataIntegrityViolationException("duplicate key");
		willThrow(duplicateKey)
			.given(groupRepository).insert(any());

		assertThatThrownBy(() -> adminService.createGroup(
			new NewCommonCodeGroup("race_group", "경쟁 그룹", null, true)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_DUPLICATE))
			.hasCause(duplicateKey);
	}

	@Test
	@DisplayName("코드 INSERT 중 중복 키가 발생하면 CC003 예외로 변환한다")
	void translateDuplicateKeyOnCreateCode() {
		given(groupRepository.existsById("AMENITY_TYPE")).willReturn(true);
		given(commonCodeRepository.existsById(any())).willReturn(false);
		DataIntegrityViolationException duplicateKey = new DataIntegrityViolationException("duplicate key");
		willThrow(duplicateKey)
			.given(commonCodeRepository).insert(any());

		assertThatThrownBy(() -> adminService.create("AMENITY_TYPE",
			new NewCommonCode("WIFI", "무선 인터넷", null, 1, true)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_DUPLICATE))
			.hasCause(duplicateKey);
	}

	@Test
	@DisplayName("코드 생성은 JVM Locale과 무관하게 ASCII 대문자로 정규화한다")
	void normalizeCreatedCodeWithRootLocale() {
		Locale previousLocale = Locale.getDefault();
		try {
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));
			given(groupRepository.existsById("AMENITY_TYPE")).willReturn(true);
			given(commonCodeRepository.existsById(new CommonCodeId("AMENITY_TYPE", "WIFI")))
				.willReturn(false);

			CommonCodeDetail detail = adminService.create(
				"AMENITY_TYPE",
				new NewCommonCode("wifi", "무선 인터넷", null, 1, true));

			assertThat(detail.code()).isEqualTo("WIFI");
		} finally {
			Locale.setDefault(previousLocale);
		}
	}

	@Test
	@DisplayName("코드 수정 조회는 JVM Locale과 무관하게 ASCII 대문자로 정규화한다")
	void normalizeUpdatedCodeWithRootLocale() {
		Locale previousLocale = Locale.getDefault();
		try {
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));
			CommonCode commonCode = CommonCode.builder()
				.groupCode("AMENITY_TYPE")
				.code("WIFI")
				.name("무선 인터넷")
				.sortOrder(1)
				.active(true)
				.build();
			given(groupRepository.existsById("AMENITY_TYPE")).willReturn(true);
			given(commonCodeRepository.findByIdForUpdate("AMENITY_TYPE", "WIFI"))
				.willReturn(Optional.of(commonCode));

			CommonCodeDetail detail = adminService.update(
				"AMENITY_TYPE",
				"wifi",
				new CommonCodePatch("와이파이", null, null, null));

			assertThat(detail.code()).isEqualTo("WIFI");
			assertThat(detail.name()).isEqualTo("와이파이");
		} finally {
			Locale.setDefault(previousLocale);
		}
	}
}
