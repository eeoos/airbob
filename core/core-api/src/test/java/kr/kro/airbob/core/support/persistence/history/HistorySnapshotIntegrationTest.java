package kr.kro.airbob.core.support.persistence.history;

import static org.assertj.core.api.Assertions.*;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.api.controller.v1.member.request.MemberRequestDto;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationCommandService;
import kr.kro.airbob.core.domain.accommodation.AccommodationHistory;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationHistoryRepository;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberHistory;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.domain.member.MemberStatus;
import kr.kro.airbob.core.domain.member.repository.MemberHistoryRepository;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;

@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@DisplayName("이력 테이블 SCD2 동작 통합 테스트")
@MockElasticsearchAndS3
class HistorySnapshotIntegrationTest extends ContainerContextTest {

	@Autowired
	private MemberService memberService;
	@Autowired
	private MemberRepository memberRepository;
	@Autowired
	private MemberHistoryRepository memberHistoryRepository;
	@Autowired
	private AccommodationCommandService accommodationCommandService;
	@Autowired
	private AccommodationRepository accommodationRepository;
	@Autowired
	private AccommodationHistoryRepository accommodationHistoryRepository;

	@BeforeEach
	@AfterEach
	void clean() {
		accommodationHistoryRepository.deleteAllInBatch();
		memberHistoryRepository.deleteAllInBatch();
		accommodationRepository.deleteAllInBatch();
		memberRepository.deleteAllInBatch();
	}

	@Test
	@DisplayName("숙소 이력 스냅샷은 원본 숙소의 시간대 식별자를 복사한다")
	void accommodationHistoryCopiesTimeZoneId() {
		Accommodation accommodation = Accommodation.builder()
			.id(1L)
			.timeZoneId("America/New_York")
			.status(AccommodationStatus.DRAFT)
			.build();

		AccommodationHistory history = AccommodationHistory.of(
			accommodation, ChangeType.UPDATE, "시간대 변경", LocalDateTime.of(2026, 8, 12, 0, 0));

		assertThat(history.getTimeZoneId()).isEqualTo("America/New_York");
	}

	@Test
	@DisplayName("member: 가입 시 CREATE 스냅샷 1행이 현재 행으로 남는다")
	void memberHistoryStartsWithCreateSnapshot() {
		// 가입 → 첫 데이터(CREATE)부터 기록
		memberService.createMember(MemberRequestDto.Signup.builder()
			.nickname("kim").email("kim@test.com").password("password1").build().toNewMember());
		Member member = memberRepository.findAll().get(0);

		List<MemberHistory> afterCreate = memberHistoryRepository.findAll();
		assertThat(afterCreate).hasSize(1);
		MemberHistory created = afterCreate.get(0);
		assertThat(created.getChangeType()).isEqualTo(ChangeType.CREATE);
		assertThat(created.getStatus()).isEqualTo(MemberStatus.ACTIVE);
		assertThat(created.getMemberId()).isEqualTo(member.getId());
		assertThat(created.getHistoryCreatedAt()).isNotNull();
		assertThat(created.getValidTo()).isEqualTo(HistoryConstants.FOREVER); // 현재 행 = 센티넬
	}

	@Test
	@DisplayName("accommodation: 생성 시 CREATE 스냅샷 1행, 삭제 시 직전행 close + DELETE 스냅샷 open (SCD2)")
	void accommodationHistoryScd2() {
		Member host = memberRepository
			.save(Member.builder().email("host@test.com").nickname("host").password("synthetic-password-hash").build());

		Long accommodationId = accommodationCommandService.createAccommodation(host.getId());

		List<AccommodationHistory> afterCreate = accommodationHistoryRepository.findAll();
		assertThat(afterCreate).hasSize(1);
		AccommodationHistory createdHistory = afterCreate.get(0);
		assertThat(createdHistory.getChangeType()).isEqualTo(ChangeType.CREATE);
		assertThat(createdHistory.getStatus()).isEqualTo(AccommodationStatus.DRAFT);
		assertThat(createdHistory.getAccommodationId()).isEqualTo(accommodationId);
		assertThat(createdHistory.getValidTo()).isEqualTo(HistoryConstants.FOREVER);

		accommodationCommandService.deleteAccommodation(accommodationId, host.getId());

		List<AccommodationHistory> afterDelete = accommodationHistoryRepository.findAll();
		assertThat(afterDelete).hasSize(2);

		List<AccommodationHistory> current = afterDelete.stream()
			.filter(h -> h.getValidTo().equals(HistoryConstants.FOREVER)).toList();
		assertThat(current).hasSize(1);
		assertThat(current.get(0).getChangeType()).isEqualTo(ChangeType.DELETE);
		assertThat(current.get(0).getStatus()).isEqualTo(AccommodationStatus.DELETED);

		AccommodationHistory closed = afterDelete.stream()
			.filter(h -> !h.getValidTo().equals(HistoryConstants.FOREVER)).findFirst().orElseThrow();
		assertThat(closed.getChangeType()).isEqualTo(ChangeType.CREATE);
		assertThat(closed.getValidTo()).isBefore(HistoryConstants.FOREVER);
	}
}
