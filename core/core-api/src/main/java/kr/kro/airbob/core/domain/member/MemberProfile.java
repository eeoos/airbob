package kr.kro.airbob.core.domain.member;

public record MemberProfile(Long id, String email, String nickname, MemberRole role) {
}
