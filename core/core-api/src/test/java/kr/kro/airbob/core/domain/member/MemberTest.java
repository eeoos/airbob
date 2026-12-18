package kr.kro.airbob.core.domain.member;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mindrot.jbcrypt.BCrypt;

// 로그인의 비밀번호 비교 규칙, 저장 해시가 없거나 깨진 옛 행도 예외 없이 불일치
class MemberTest {

	@Test
	@DisplayName("저장된 BCrypt 해시와 같은 비밀번호만 일치하고, 해시가 없거나 BCrypt 형식이 아니거나 입력이 없으면 불일치다")
	void matchesOnlyTheStoredBcryptPassword() {
		Member member = Member.builder().password(BCrypt.hashpw("password1", BCrypt.gensalt(4))).build();

		assertThat(member.matchesPassword("password1")).isTrue();
		assertThat(member.matchesPassword("password2")).isFalse();
		assertThat(member.matchesPassword(null)).isFalse();
		assertThat(Member.builder().build().matchesPassword("password1")).isFalse();
		assertThat(Member.builder().password("password1").build().matchesPassword("password1")).isFalse();
	}
}
