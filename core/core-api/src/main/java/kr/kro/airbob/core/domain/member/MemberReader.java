package kr.kro.airbob.core.domain.member;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * 다른 도메인이 MemberRepository 대신 회원을 읽는 Implement 컴포넌트
 * readActive로 시작하는 메서드는 로그인한 회원(세션 회원)용, 세션은 남았는데 회원이 활성이 아니면 인증이 끝난 것으로 보아 401/M004
 */
@Component
@RequiredArgsConstructor
public class MemberReader {

	private final MemberRepository memberRepository;

	public Member readActive(Long memberId) {
		return memberRepository.findByIdAndStatus(memberId, MemberStatus.ACTIVE)
			.orElseThrow(() -> new CoreException(ErrorType.UNAUTHORIZED_ACCESS));
	}

	/** 상태와 관계없이 회원 행이 있는지 */
	public boolean exists(Long memberId) {
		return memberRepository.existsById(memberId);
	}

	/** 조회 없이 회원 참조(프록시)를 만든다. 존재 확인이 필요 없는 연관관계 저장용이다. */
	public Member readReference(Long memberId) {
		return memberRepository.getReferenceById(memberId);
	}

	/**
	 * 로그인용 이메일의 활성 회원
	 * 없으면 호출자가 비밀번호 불일치와 같게 거절
	 */
	public Optional<Member> findActiveByEmail(String email) {
		return memberRepository.findByEmailAndStatus(email, MemberStatus.ACTIVE);
	}

	/**
	 * 회원이 지금 활성이고 비밀번호 해시가 그대로인지
	 * 로그인이 세션을 저장한 뒤 다시 확인할 때 씀
	 * 자기 트랜잭션에서 회원 행을 FOR SHARE로 읽어, 커밋 전인 회원 변경(상태를 바꾸고 세션을 무효화하는 중 등)이 있으면 그 커밋을 기다린 뒤 판단
	 * 그래서 회원 상태를 바꾸는 쪽은 회원 행을 바꾼 뒤(커밋 전이든 뒤든) 세션을 무효화해야 그 사이 로그인한 세션도 남지 않음
	 * 엔티티가 아닌 값으로 읽어 늘 DB의 현재 값과 비교
	 */
	@Transactional(readOnly = true)
	public boolean hasActivePasswordHash(Long memberId, String passwordHash) {
		return memberRepository.findPasswordByIdAndStatusForShare(memberId, MemberStatus.ACTIVE)
			.filter(passwordHash::equals)
			.isPresent();
	}

	/**
	 * 활성 회원 행 잠금
	 * 리뷰 작성처럼 같은 회원의 작업을 직렬화할 때 씀
	 */
	public Member readActiveForUpdate(Long memberId) {
		return memberRepository.findByIdAndStatusForUpdate(memberId, MemberStatus.ACTIVE)
			.orElseThrow(() -> new CoreException(ErrorType.UNAUTHORIZED_ACCESS));
	}

	/**
	 * 회원 행들을 ID 오름차순으로 잠그고, 잠금 이후의 현재 행으로 다시 읽는다(역할 변경용).
	 * 없는 ID는 결과에 빠진다.
	 */
	public Map<Long, Member> readAllForUpdate(Collection<Long> memberIds) {
		List<Long> ids = memberIds.stream().distinct().sorted().toList();
		List<Member> lockedMembers = memberRepository.findAllByIdForUpdate(ids).stream()
			.sorted(Comparator.comparing(Member::getId))
			.toList();
		lockedMembers.forEach(memberRepository::refreshWithWriteLock);
		return lockedMembers.stream().collect(toMap(Member::getId, identity()));
	}

	public MemberProfile readActiveProfile(Long memberId) {
		return memberRepository.findProfileByIdAndStatus(memberId, MemberStatus.ACTIVE)
			.orElseThrow(() -> new CoreException(ErrorType.UNAUTHORIZED_ACCESS));
	}

	/**
	 * 활성 회원의 역할
	 * 회원이 없거나 활성이 아니면 빈 값
	 */
	public Optional<MemberRole> findActiveRole(Long memberId) {
		return memberRepository.findRoleByIdAndStatus(memberId, MemberStatus.ACTIVE);
	}
}
