package kr.kro.airbob.core.domain.member;

import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.member.port.SessionInvalidator;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MemberService {

	private final MemberReader memberReader;
	private final MemberWriter memberWriter;
	private final SessionInvalidator sessionInvalidator;

	@Transactional
	public void createMember(NewMember newMember) {
		memberWriter.create(newMember);
	}

	@Transactional
	public void deleteMember(Long memberId, String reason) {
		Member member = memberReader.readForUpdate(memberId);
		memberWriter.withdraw(member, reason);
		sessionInvalidator.invalidateAll(memberId);
	}

	/**
	 * 관리자 경로 인가용 활성 회원의 역할, 회원이 없거나 활성이 아니면 빈 값
	 * 세션에는 회원 ID만 있어 상태와 역할은 매번 DB에서 확인
	 */
	@Transactional(readOnly = true)
	public Optional<MemberRole> getActiveRole(Long memberId) {
		return memberReader.findActiveRole(memberId);
	}

	@Transactional(readOnly = true)
	public MemberProfile getMemberInfo(Long memberId) {
		return memberReader.readActiveProfile(memberId);
	}
}
