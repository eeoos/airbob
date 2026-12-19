package kr.kro.airbob.core.domain.commoncode;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.persistence.EntityManager;
import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.commoncode.repository.CommonCodeGroupRepository;
import kr.kro.airbob.core.domain.commoncode.repository.CommonCodeRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 공통 코드 관리 서비스 통합 테스트
 * 관리자 쓰기의 DB 반영과 커밋 뒤 같은 서버 공개 조회 캐시 비우기 확인
 */
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@DisplayName("공통 코드 관리 서비스 통합 테스트")
@MockElasticsearchAndS3
class CommonCodeAdminServiceIntegrationTest extends ContainerContextTest {

	@Autowired
	private CommonCodeAdminService adminService;
	@Autowired
	private CommonCodeService commonCodeService;
	@Autowired
	private CommonCodeReader commonCodeReader;
	@Autowired
	private CommonCodeGroupRepository groupRepository;
	@Autowired
	private CommonCodeRepository commonCodeRepository;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@Autowired
	private EntityManager entityManager;

	@Test
	@DisplayName("새 코드를 만들면 커밋 뒤 같은 서버의 그 그룹 캐시를 비워 공개 목록과 숙소 검증에 바로 보인다")
	void createEvictsCachedGroupAfterCommit() {
		// 생성 전 상태를 캐시에 적재
		assertThat(commonCodeReader.isValidCode(CommonCodeGroups.AMENITY_TYPE, "SAUNA")).isFalse();

		adminService.create(CommonCodeGroups.AMENITY_TYPE,
			new NewCommonCode("SAUNA", "사우나", null, 99, true));

		assertThat(commonCodeReader.isValidCode(CommonCodeGroups.AMENITY_TYPE, "SAUNA")).isTrue();
		assertThat(commonCodeService.getCodes(CommonCodeGroups.AMENITY_TYPE))
			.anyMatch(code -> code.code().equals("SAUNA") && code.name().equals("사우나"));
	}

	@Test
	@DisplayName("이름을 고치면 커밋 뒤 같은 서버의 공개 목록에 새 이름이 바로 보인다")
	void updateEvictsCachedGroupAfterCommit() {
		assertThat(commonCodeService.getCodes(CommonCodeGroups.ACCOMMODATION_TYPE))
			.anyMatch(code -> code.code().equals("HOTEL_ROOM") && code.name().equals("호텔 객실"));

		adminService.update(CommonCodeGroups.ACCOMMODATION_TYPE, "HOTEL_ROOM",
			new CommonCodePatch("호텔룸", null, null, null));

		assertThat(commonCodeService.getCodes(CommonCodeGroups.ACCOMMODATION_TYPE))
			.anyMatch(code -> code.code().equals("HOTEL_ROOM") && code.name().equals("호텔룸"));
	}

	@Test
	@DisplayName("코드 하나를 비활성화하면 커밋 직후 같은 서버의 공개 목록과 숙소 검증에서 그 코드만 빠지고, 다시 활성화하면 돌아온다")
	void deactivationHidesOnlyThatCodeRightAfterCommit() {
		assertThat(commonCodeReader.isValidCode(CommonCodeGroups.ACCOMMODATION_TYPE, "CASTLE")).isTrue();
		List<String> before = codes(CommonCodeGroups.ACCOMMODATION_TYPE);

		adminService.update(CommonCodeGroups.ACCOMMODATION_TYPE, "CASTLE",
			new CommonCodePatch(null, null, null, false));

		assertThat(commonCodeReader.isValidCode(CommonCodeGroups.ACCOMMODATION_TYPE, "CASTLE")).isFalse();
		assertThat(codes(CommonCodeGroups.ACCOMMODATION_TYPE))
			.isEqualTo(before.stream().filter(code -> !code.equals("CASTLE")).toList());

		adminService.update(CommonCodeGroups.ACCOMMODATION_TYPE, "CASTLE",
			new CommonCodePatch(null, null, null, true));

		assertThat(codes(CommonCodeGroups.ACCOMMODATION_TYPE)).isEqualTo(before);
	}

	@Test
	@DisplayName("캐시 적재는 부른 트랜잭션과 따로 커밋된 값을 읽고, 관리자 변경의 커밋 전에 다시 적재한 옛 값도 커밋 뒤 비운다")
	void loadsCommittedValuesAndEvictsAfterCommit() {
		adminService.createGroup(new NewCommonCodeGroup("DOC_COMMIT_GROUP", "커밋 그룹", null, true));
		adminService.create("DOC_COMMIT_GROUP", new NewCommonCode("WIFI", "와이파이", null, 0, true));

		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			adminService.update("DOC_COMMIT_GROUP", "WIFI", new CommonCodePatch(null, null, null, false));
			// 아직 커밋하지 않은 비활성화는 보이지 않음
			assertThat(commonCodeReader.isValidCode("DOC_COMMIT_GROUP", "WIFI")).isTrue();
		});

		assertThat(commonCodeReader.isValidCode("DOC_COMMIT_GROUP", "WIFI")).isFalse();
	}

	@Test
	@DisplayName("관리자 조회는 비활성 코드도 포함한다")
	void adminListIncludesInactive() {
		adminService.update(CommonCodeGroups.AMENITY_TYPE, "BALCONY",
			new CommonCodePatch(null, null, null, false));

		assertThat(adminService.getAll(CommonCodeGroups.AMENITY_TYPE))
			.anyMatch(c -> c.code().equals("BALCONY") && !c.active());
	}

	@Test
	@DisplayName("중복 코드 생성·없는 그룹·없는 코드 수정은 예외")
	void invalidCases() {
		assertThatThrownBy(() -> adminService.create(CommonCodeGroups.AMENITY_TYPE,
			new NewCommonCode("WIFI", "중복", null, 1, true)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_DUPLICATE));

		assertThatThrownBy(() -> adminService.getAll("NOT_A_GROUP"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));

		assertThatThrownBy(() -> adminService.update(CommonCodeGroups.AMENITY_TYPE, "NOPE",
			new CommonCodePatch("x", null, null, null)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_NOT_FOUND));
	}

	@Test
	@DisplayName("그룹 목록은 비활성을 포함해 그룹 코드의 글자 코드 순(밑줄은 영문자 뒤)으로 반환한다")
	void listGroupsInCodeOrder() {
		adminService.createGroup(new NewCommonCodeGroup(
			"ZZ_LIST_GROUP", "목록 그룹", null, false));
		adminService.createGroup(new NewCommonCodeGroup("A_LIST_GROUP", "밑줄 목록 그룹", null, true));
		adminService.createGroup(new NewCommonCodeGroup("AB_LIST_GROUP", "영문 목록 그룹", null, true));

		List<CommonCodeGroupDetail> groups = adminService.getGroups();

		assertThat(groups)
			.extracting(CommonCodeGroupDetail::groupCode)
			.isSorted()
			.contains("AMENITY_TYPE", "ACCOMMODATION_TYPE", "ZZ_LIST_GROUP")
			.containsSubsequence("AB_LIST_GROUP", "A_LIST_GROUP");
		assertThat(groups)
			.anyMatch(group -> group.groupCode().equals("ZZ_LIST_GROUP") && !group.active());
	}

	@Test
	@DisplayName("그룹 생성은 코드를 대문자로 바꾸고 활성 기본값을 적용한다")
	void createGroup() {
		CommonCodeGroupDetail created = adminService.createGroup(
			new NewCommonCodeGroup("payment_method", "결제 수단", null, null));

		assertThat(created.groupCode()).isEqualTo("PAYMENT_METHOD");
		assertThat(created.groupName()).isEqualTo("결제 수단");
		assertThat(created.active()).isTrue();

		CommonCodeGroup saved = groupRepository.findById("PAYMENT_METHOD").orElseThrow();
		assertThat(saved.getGroupName()).isEqualTo("결제 수단");
		assertThat(saved.isActive()).isTrue();
	}

	@Test
	@DisplayName("이미 존재하는 그룹 코드는 생성할 수 없다")
	void rejectDuplicateGroup() {
		assertThatThrownBy(() -> adminService.createGroup(
			new NewCommonCodeGroup("amenity_type", "중복 그룹", null, true)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_DUPLICATE));
	}

	@Test
	@DisplayName("중복 그룹 INSERT는 기존 그룹을 덮어쓰지 않는다")
	void duplicateGroupInsertDoesNotOverwriteExistingGroup() {
		adminService.createGroup(new NewCommonCodeGroup(
			"INSERT_ONLY_GROUP", "최초 이름", "최초 설명", true));

		CommonCodeGroup duplicate = CommonCodeGroup.builder()
			.groupCode("INSERT_ONLY_GROUP")
			.groupName("덮어쓴 이름")
			.description("덮어쓴 설명")
			.active(false)
			.build();

		assertThatThrownBy(() -> groupRepository.insert(duplicate))
			.isInstanceOf(DataIntegrityViolationException.class);

		CommonCodeGroup saved = groupRepository.findById("INSERT_ONLY_GROUP").orElseThrow();
		assertThat(saved.getGroupName()).isEqualTo("최초 이름");
		assertThat(saved.getDescription()).isEqualTo("최초 설명");
		assertThat(saved.isActive()).isTrue();
	}

	@Test
	@DisplayName("중복 코드 INSERT는 기존 공통 코드를 덮어쓰지 않는다")
	void duplicateCodeInsertDoesNotOverwriteExistingCode() {
		CommonCode duplicate = CommonCode.builder()
			.groupCode(CommonCodeGroups.AMENITY_TYPE)
			.code("WIFI")
			.name("덮어쓴 이름")
			.description("덮어쓴 설명")
			.sortOrder(999)
			.active(false)
			.build();

		assertThatThrownBy(() -> commonCodeRepository.insert(duplicate))
			.isInstanceOf(DataIntegrityViolationException.class);

		CommonCode saved = commonCodeRepository.findById(
			new CommonCodeId(CommonCodeGroups.AMENITY_TYPE, "WIFI")).orElseThrow();
		assertThat(saved.getName()).isEqualTo("무선 인터넷");
		assertThat(saved.getDescription()).isNull();
		assertThat(saved.getSortOrder()).isEqualTo(1);
		assertThat(saved.isActive()).isTrue();
	}

	@Test
	@DisplayName("그룹 수정은 전달된 필드만 변경한다")
	void updateGroup() {
		adminService.createGroup(new NewCommonCodeGroup(
			"GROUP_UPDATE", "기존 이름", "기존 설명", true));

		CommonCodeGroupDetail updated = adminService.updateGroup(
			"group_update", new CommonCodeGroupPatch("새 이름", null, false));

		assertThat(updated.groupCode()).isEqualTo("GROUP_UPDATE");
		assertThat(updated.groupName()).isEqualTo("새 이름");
		assertThat(updated.description()).isEqualTo("기존 설명");
		assertThat(updated.active()).isFalse();

		CommonCodeGroup saved = groupRepository.findById("GROUP_UPDATE").orElseThrow();
		assertThat(saved.getGroupName()).isEqualTo("새 이름");
		assertThat(saved.getDescription()).isEqualTo("기존 설명");
		assertThat(saved.isActive()).isFalse();
	}

	@Test
	@DisplayName("빈 설명으로 그룹 설명을 제거할 수 있다")
	void clearGroupDescription() {
		adminService.createGroup(new NewCommonCodeGroup(
			"GROUP_CLEAR_DESCRIPTION", "설명 제거 그룹", "기존 설명", true));

		CommonCodeGroupDetail updated = adminService.updateGroup(
			"GROUP_CLEAR_DESCRIPTION", new CommonCodeGroupPatch(null, "", null));

		assertThat(updated.groupName()).isEqualTo("설명 제거 그룹");
		assertThat(updated.description()).isEmpty();
		assertThat(updated.active()).isTrue();

		CommonCodeGroup saved = groupRepository.findById("GROUP_CLEAR_DESCRIPTION").orElseThrow();
		assertThat(saved.getDescription()).isEmpty();
	}

	@Test
	@DisplayName("존재하지 않는 그룹은 수정할 수 없다")
	void rejectMissingGroupUpdate() {
		assertThatThrownBy(() -> adminService.updateGroup(
			"MISSING_GROUP", new CommonCodeGroupPatch("새 이름", null, null)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));
	}

	@Test
	@DisplayName("경로의 그룹·코드 값은 앞뒤 공백을 지우지 않아 공백이 붙은 값은 없는 그룹·코드로 404이고 아무것도 바뀌지 않는다")
	void treatsPathValueWithSurroundingSpacesAsMissing() {
		assertThatThrownBy(() -> adminService.updateGroup(
			" AMENITY_TYPE ", new CommonCodeGroupPatch("바뀐 이름", null, null)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));
		assertThatThrownBy(() -> adminService.update(
			CommonCodeGroups.AMENITY_TYPE, " WIFI ", new CommonCodePatch("바뀐 이름", null, null, null)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_NOT_FOUND));

		assertThat(groupRepository.findById(CommonCodeGroups.AMENITY_TYPE).orElseThrow().getGroupName())
			.isEqualTo("편의시설");
		assertThat(commonCodeRepository.findById(new CommonCodeId(CommonCodeGroups.AMENITY_TYPE, "WIFI"))
			.orElseThrow().getName()).isEqualTo("무선 인터넷");
	}

	@Test
	@DisplayName("악센트·전각처럼 대문자로 바꿔도 글자가 다른 그룹·코드 값은 없는 그룹·코드로 404다")
	void distinguishesAccentAndWidthVariants() {
		assertThatThrownBy(() -> commonCodeService.getCodes("ÀMENITY_TYPE"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));
		assertThatThrownBy(() -> adminService.getAll("ＡMENITY_TYPE"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));
		assertThatThrownBy(
			() -> adminService.create("ÀMENITY_TYPE", new NewCommonCode("SAUNA_X", "사우나", null, 0, true)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));
		assertThatThrownBy(() -> adminService.update(
			CommonCodeGroups.AMENITY_TYPE, "WÌFI", new CommonCodePatch("바뀐 이름", null, null, null)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_NOT_FOUND));
	}

	@Test
	@DisplayName("새 활성 그룹에 등록한 코드는 공개 조회에서 사용할 수 있다")
	void useNewGroupFromPublicCache() {
		adminService.createGroup(new NewCommonCodeGroup(
			"DELIVERY_METHOD", "배송 방식", null, true));
		adminService.create("DELIVERY_METHOD",
			new NewCommonCode("QUICK", "퀵 배송", null, 1, true));

		assertThat(commonCodeService.getCodes("DELIVERY_METHOD"))
			.extracting(CommonCodeDetail::code)
			.containsExactly("QUICK");
	}

	@Test
	@DisplayName("비활성 그룹의 공개 조회는 없는 그룹과 같은 404(CC001)이고, 관리자 조회에는 그대로 보인다")
	void hidesInactiveGroupFromPublicQuery() {
		adminService.createGroup(new NewCommonCodeGroup(
			"INACTIVE_DYNAMIC_GROUP", "비활성 동적 그룹", null, false));
		adminService.create("INACTIVE_DYNAMIC_GROUP",
			new NewCommonCode("HIDDEN", "숨김 코드", null, 1, true));

		assertThatThrownBy(() -> commonCodeService.getCodes("INACTIVE_DYNAMIC_GROUP"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));
		assertThat(commonCodeReader.isValidCode("INACTIVE_DYNAMIC_GROUP", "HIDDEN")).isFalse();
		assertThat(adminService.getGroups())
			.anyMatch(group -> group.groupCode().equals("INACTIVE_DYNAMIC_GROUP") && !group.active());
		assertThat(adminService.getAll("INACTIVE_DYNAMIC_GROUP")).extracting(CommonCodeDetail::code)
			.containsExactly("HIDDEN");
	}

	@Test
	void concurrentCreatesKeepOneGroupAndOneCodeAndReturnDomainConflicts() throws Exception {
		var groups = race(
			() -> adminService.createGroup(new NewCommonCodeGroup("DOC_RACE_GROUP", "동시 그룹", null, null)));
		assertThat(groups.stream().filter(CommonCodeGroupDetail.class::isInstance)).hasSize(1);
		assertThat(groups.stream().filter(result -> result instanceof CoreException exception
			&& exception.getErrorType() == ErrorType.COMMON_CODE_GROUP_DUPLICATE)).hasSize(7);
		var codes = race(
			() -> adminService.create("DOC_RACE_GROUP", new NewCommonCode("RACE_CODE", "동시 코드", null, null, null)));
		assertThat(codes.stream().filter(CommonCodeDetail.class::isInstance)).hasSize(1);
		assertThat(codes.stream().filter(result -> result instanceof CoreException exception
			&& exception.getErrorType() == ErrorType.COMMON_CODE_DUPLICATE)).hasSize(7);
		assertThat(adminService.getAll("DOC_RACE_GROUP")).hasSize(1);
	}

	@Test
	@DisplayName("다른 서버의 캐시는 없는 그룹을 담지 않아 생성이 바로 보이고, 있는 그룹은 적재 뒤 1분 동안 옛 결과다")
	void otherServerCacheKeepsExistingGroupsForOneMinute() {
		AtomicLong nanos = new AtomicLong();
		// 관리자 변경이 비우지 않는 다른 서버의 캐시
		var otherServer = new CommonCodeReader(groupRepository, commonCodeRepository, CommonCodeCache.of(
			groupRepository, commonCodeRepository, TransactionOperations.withoutTransaction(), nanos::get));
		assertThatThrownBy(() -> otherServer.readActiveCodes("DOC_CACHE_GROUP"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));
		adminService.createGroup(new NewCommonCodeGroup("DOC_CACHE_GROUP", "캐시 그룹", null, true));
		adminService.create("DOC_CACHE_GROUP", new NewCommonCode("WIFI", "와이파이", null, 0, true));

		assertThat(otherServer.readActiveCodes("DOC_CACHE_GROUP")).extracting(CommonCodeDetail::code)
			.containsExactly("WIFI");

		adminService.update("DOC_CACHE_GROUP", "WIFI", new CommonCodePatch(null, null, null, false));
		nanos.addAndGet(Duration.ofSeconds(59).toNanos());
		assertThat(otherServer.readActiveCodes("DOC_CACHE_GROUP")).extracting(CommonCodeDetail::code)
			.containsExactly("WIFI");
		nanos.addAndGet(Duration.ofSeconds(2).toNanos());
		assertThat(otherServer.readActiveCodes("DOC_CACHE_GROUP")).isEmpty();

		adminService.updateGroup("DOC_CACHE_GROUP", new CommonCodeGroupPatch(null, null, false));
		assertThat(otherServer.readActiveCodes("DOC_CACHE_GROUP")).isEmpty();
		nanos.addAndGet(Duration.ofSeconds(61).toNanos());
		assertThatThrownBy(() -> otherServer.readActiveCodes("DOC_CACHE_GROUP"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));
	}

	@Test
	void createDefaultsAndPatchNullEmptyAndNegativeOrderMatchStoredValues() {
		var group = adminService.createGroup(new NewCommonCodeGroup("DOC_PATCH_GROUP", "그룹", "설명", null));
		assertThat(group.active()).isTrue();
		var created = adminService.create("DOC_PATCH_GROUP", new NewCommonCode("wifi", "와이파이", "설명", null, null));
		assertThat(created.code()).isEqualTo("WIFI");
		assertThat(created.sortOrder()).isZero();
		assertThat(created.active()).isTrue();
		assertThat(adminService.update("DOC_PATCH_GROUP", "wifi", new CommonCodePatch(null, null, null, null)))
			.isEqualTo(created);
		assertThat(adminService.updateGroup("DOC_PATCH_GROUP", new CommonCodeGroupPatch(null, null, null)))
			.isEqualTo(group);
		var updated = adminService.update("DOC_PATCH_GROUP", "wifi", new CommonCodePatch(null, "", -1, false));
		assertThat(updated.description()).isEmpty();
		assertThat(updated.name()).isEqualTo("와이파이");
		assertThat(updated.sortOrder()).isEqualTo(-1);
		assertThat(updated.active()).isFalse();
		assertThat(adminService.getAll("DOC_PATCH_GROUP")).containsExactly(updated);
		assertThatThrownBy(
			() -> adminService.update("DOC_MISSING_GROUP", "WIFI", new CommonCodePatch(null, null, null, null)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_GROUP_NOT_FOUND));
		assertThatThrownBy(
			() -> adminService.update("DOC_PATCH_GROUP", "MISSING", new CommonCodePatch(null, null, null, null)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COMMON_CODE_NOT_FOUND));
	}

	@Test
	@DisplayName("같은 코드·그룹의 다른 필드를 동시에 고치면 뒤 요청이 앞 요청의 커밋을 기다려 두 변경이 모두 남는다")
	void concurrentPatchesKeepBothChanges() throws Exception {
		adminService.createGroup(new NewCommonCodeGroup("DOC_LOCK_GROUP", "잠금 그룹", "a", true));
		adminService.create("DOC_LOCK_GROUP", new NewCommonCode("WIFI", "와이파이", null, 1, true));

		overlap(() -> adminService.update("DOC_LOCK_GROUP", "WIFI", new CommonCodePatch(null, null, 3, null)),
			() -> adminService.update("DOC_LOCK_GROUP", "WIFI", new CommonCodePatch(null, null, null, false)));
		overlap(() -> adminService.updateGroup("DOC_LOCK_GROUP", new CommonCodeGroupPatch(null, "b", null)),
			() -> adminService.updateGroup("DOC_LOCK_GROUP", new CommonCodeGroupPatch(null, null, false)));

		assertThat(adminService.getAll("DOC_LOCK_GROUP")).singleElement().satisfies(code -> {
			assertThat(code.sortOrder()).isEqualTo(3);
			assertThat(code.active()).isFalse();
		});
		assertThat(adminService.getGroups()).filteredOn(group -> group.groupCode().equals("DOC_LOCK_GROUP"))
			.singleElement().satisfies(group -> {
				assertThat(group.description()).isEqualTo("b");
				assertThat(group.active()).isFalse();
			});
	}

	@Test
	@DisplayName("공개·관리자 코드 조회는 정렬 순서가 같으면 코드의 글자 코드 순(밑줄은 영문자 뒤)으로 반환한다")
	void publicAndAdminListsOrderBySortOrderThenCode() {
		String groupCode = "CODE_ORDER_GROUP";
		adminService.createGroup(new NewCommonCodeGroup(groupCode, "정렬 검증 그룹", null, true));
		adminService.create(groupCode, new NewCommonCode("A_LAST", "마지막 코드", null, 1, true));
		adminService.create(groupCode, new NewCommonCode("CHARLIE", "가 표시명", null, null, true));
		adminService.create(groupCode, new NewCommonCode("BRAVO", "나 표시명", null, 0, false));
		adminService.create(groupCode, new NewCommonCode("ALPHA", "다 표시명", null, null, true));
		adminService.create(groupCode, new NewCommonCode("Z_FIRST", "첫 코드", null, -1, true));
		adminService.create(groupCode, new NewCommonCode("A_ZULU", "라 표시명", null, 0, true));

		assertThat(adminService.getAll(groupCode))
			.extracting(CommonCodeDetail::code)
			.containsExactly("Z_FIRST", "ALPHA", "A_ZULU", "BRAVO", "CHARLIE", "A_LAST");
		assertThat(commonCodeService.getCodes(groupCode))
			.extracting(CommonCodeDetail::code)
			.containsExactly("Z_FIRST", "ALPHA", "A_ZULU", "CHARLIE", "A_LAST");
	}

	@Test
	void maximumLengthValuesPersistAndCodeOrderUsesSignedIntegerBoundaries() {
		String groupCode = "G".repeat(50), name = "이".repeat(100), description = "설".repeat(255);
		var group = adminService.createGroup(new NewCommonCodeGroup(groupCode, name, description, null));
		assertThat(group.groupName()).isEqualTo(name);
		assertThat(group.description()).isEqualTo(description);
		adminService.create(groupCode, new NewCommonCode("A".repeat(50), name, description, Integer.MAX_VALUE, true));
		adminService.create(groupCode, new NewCommonCode("FIRST", "첫 코드", null, Integer.MIN_VALUE, true));
		assertThat(adminService.getAll(groupCode)).extracting(CommonCodeDetail::code).containsExactly("FIRST",
			"A".repeat(50));
		assertThat(commonCodeService.getCodes(groupCode)).extracting(CommonCodeDetail::sortOrder)
			.containsExactly(Integer.MIN_VALUE, Integer.MAX_VALUE);
	}

	private List<String> codes(String groupCode) {
		return commonCodeService.getCodes(groupCode).stream().map(CommonCodeDetail::code).toList();
	}

	/**
	 * 앞 변경을 반영(flush)한 채 커밋하지 않고, 뒤 변경이 행 잠금을 기다리는 것을 확인한 뒤 앞 변경을 커밋
	 * 잠그지 않고 읽으면 뒤 변경은 앞 커밋 전의 값을 읽은 채 기다리다 그 값으로 덮어씀
	 */
	private void overlap(Runnable first, Runnable second) throws Exception {
		CountDownLatch firstApplied = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(2)) {
			Future<?> holder = executor.submit(() -> new TransactionTemplate(transactionManager)
				.executeWithoutResult(status -> {
					first.run();
					entityManager.flush();
					firstApplied.countDown();
					try {
						if (!release.await(20, TimeUnit.SECONDS)) {
							throw new IllegalStateException("release timeout");
						}
					} catch (InterruptedException exception) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException(exception);
					}
				}));
			assertThat(firstApplied.await(10, TimeUnit.SECONDS)).isTrue();
			Future<?> waiter = executor.submit(second);
			try {
				await().atMost(Duration.ofSeconds(10)).until(SharedContainers::hasLockWaits);
			} finally {
				release.countDown();
			}
			holder.get(20, TimeUnit.SECONDS);
			waiter.get(20, TimeUnit.SECONDS);
		}
	}

	private List<Object> race(Supplier<?> action) throws Exception {
		int workers = 8;
		var ready = new CountDownLatch(workers);
		var start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(workers)) {
			List<Future<Object>> futures = new ArrayList<>();
			for (int i = 0; i < workers; i++) {
				futures.add(executor.submit(() -> {
					ready.countDown();
					if (!start.await(10, TimeUnit.SECONDS))
						throw new IllegalStateException("race start timeout");
					try {
						return action.get();
					} catch (CoreException exception) {
						return exception;
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			List<Object> results = new ArrayList<>();
			for (var future : futures)
				results.add(future.get(20, TimeUnit.SECONDS));
			return results;
		}
	}
}
