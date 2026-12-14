package kr.kro.airbob.core.api.input;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 경로 조각·쿼리 문자열의 엄격한 퍼센트 인코딩 해석
 * 대체 문자로 바꿔 받지 않는지가 경계 사례라 스프링 없는 단위 테스트
 */
@DisplayName("경로·쿼리 퍼센트 인코딩 해석")
class PercentDecodingTest {

	@Test
	@DisplayName("쿼리를 이름별 값 목록으로 나누고 같은 이름은 보낸 순서로 모은다")
	void groupsQueryValuesByName() {
		Map<String, List<String>> parameters = PercentDecoding.decodeQuery("size=10&cursor=a%2Bb&size=20&flag&empty=");

		assertThat(parameters).containsExactly(
			Map.entry("size", List.of("10", "20")),
			Map.entry("cursor", List.of("a+b")),
			Map.entry("flag", List.of("")),
			Map.entry("empty", List.of("")));
	}

	@Test
	@DisplayName("쿼리의 +는 공백, 빈 조각은 건너뛰고 이름도 퍼센트 인코딩을 푼다")
	void decodesQueryLikeTomcat() {
		assertThat(PercentDecoding.decodeQuery("&sortType=LATEST+&&accommodation%49d=1&"))
			.containsExactly(Map.entry("sortType", List.of("LATEST ")), Map.entry("accommodationId", List.of("1")));
		assertThat(PercentDecoding.decodeQuery(null)).isEmpty();
		assertThat(PercentDecoding.decodeQuery("")).isEmpty();
		assertThat(PercentDecoding.decodeQuery("name=%ED%95%9C")).containsEntry("name", List.of("한"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"=x", "a=1&=x", "=", "a=1&=&b=2"})
	@DisplayName("이름이 빈 쿼리 조각은 Tomcat처럼 쿼리 문자열을 읽지 못한 것으로 거절한다")
	void rejectsQueryPiecesWithoutName(String query) {
		assertThatThrownBy(() -> PercentDecoding.decodeQuery(query)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	@DisplayName("경로 조각의 +는 그대로 두고 퍼센트 인코딩만 푼다")
	void keepsPlusInPathSegments() {
		assertThat(PercentDecoding.decodePathSegment("a+b%20c%3Bd")).isEqualTo("a+b c;d");
		assertThat(PercentDecoding.decodePathSegment("%EF%BC%91")).isEqualTo("１");
	}

	@ParameterizedTest
	@ValueSource(strings = {"%", "%z", "%zz", "a%2", "%G1", "%１１", "%ff", "%C0%AF", "%ED%A0%80", "%E2%82"})
	@DisplayName("잘못된 %XX와 UTF-8이 아닌 바이트(과잉 길이, 서러게이트, 잘린 문자)는 대체 문자로 바꾸지 않고 거절한다")
	void rejectsMalformedEncoding(String raw) {
		assertThatThrownBy(() -> PercentDecoding.decodePathSegment(raw)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PercentDecoding.decodeQuery("name=" + raw))
			.isInstanceOf(IllegalArgumentException.class);
	}
}
