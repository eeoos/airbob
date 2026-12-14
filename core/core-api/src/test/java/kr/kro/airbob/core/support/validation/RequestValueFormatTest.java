package kr.kro.airbob.core.support.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 경로·쿼리 원문 형식 규칙의 경계 사례
 * 스프링 없이 값만 보는 순수 함수라 단위 테스트, 관문의 연결은 InputGateContractTest
 */
@DisplayName("경로·쿼리 원문 형식 규칙")
class RequestValueFormatTest {

	@ParameterizedTest(name = "{0} → {1}")
	@CsvSource({"1, 1", "0101, 101", "0, 0", "-0, 0", "-1, -1", "9223372036854775807, 9223372036854775807",
		"-9223372036854775808, -9223372036854775808", "000000000000000000000000001, 1"})
	@DisplayName("-?[0-9]+ 10진 표기(앞자리 0 포함)를 64비트 값으로 읽는다")
	void readsDecimalLongs(String value, long expected) {
		assertThat(RequestValueFormat.parseLong(value)).hasValue(expected);
	}

	@ParameterizedTest(name = "\"{0}\"")
	@NullAndEmptySource
	@ValueSource(strings = {" ", " 1", "1 ", "1 0", "+1", "--1", "-", "0x65", "#65", "1.5", "1e2", "1_000",
		"１", "١", "१", "9223372036854775808", "-9223372036854775809", "1\n", "\u00001"})
	@DisplayName("공백·부호 +·16진·소수·지수·전각·아랍 숫자·64비트 넘침은 64비트 정수로 읽지 않는다")
	void rejectsNonDecimalLongs(String value) {
		assertThat(RequestValueFormat.parseLong(value)).isEmpty();
	}

	@Test
	@DisplayName("32비트 정수는 경계까지만 읽는다")
	void readsIntegersWithinThirtyTwoBits() {
		assertThat(RequestValueFormat.parseInt("2147483647")).hasValue(Integer.MAX_VALUE);
		assertThat(RequestValueFormat.parseInt("-2147483648")).hasValue(Integer.MIN_VALUE);
		assertThat(RequestValueFormat.parseInt("2147483648")).isEmpty();
		assertThat(RequestValueFormat.parseInt("+5")).isEmpty();
		assertThat(RequestValueFormat.parseInt("")).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = {"00000000-0000-0000-0000-000000000001", "ABCDEF00-0000-4000-8000-00000000000A",
		"abcdef00-0000-4000-8000-00000000000a", "aBcDeF00-0000-0000-0000-000000000000"})
	@DisplayName("UUID는 8-4-4-4-12 36자 16진수를 대소문자 구분 없이 받는다")
	void acceptsCanonicalUuids(String value) {
		assertThat(RequestValueFormat.isUuid(value)).isTrue();
	}

	@ParameterizedTest(name = "\"{0}\"")
	@NullAndEmptySource
	@ValueSource(strings = {"1-1-1-1-1", "00000000000000000000000000000001", "{00000000-0000-0000-0000-000000000001}",
		" 00000000-0000-0000-0000-000000000001", "00000000-0000-0000-0000-0000000000011",
		"0000000g-0000-0000-0000-000000000001", "00000000_0000_0000_0000_000000000001",
		"0000000-00000-0000-0000-000000000001", "AAAAAAAAAAAAAAAAAAAAAA==", "００000000-0000-0000-0000-000000000001"})
	@DisplayName("짧은 표기·하이픈 없는 32자·중괄호·공백·Base64·16진이 아닌 글자는 UUID가 아니다")
	void rejectsNonCanonicalUuids(String value) {
		assertThat(RequestValueFormat.isUuid(value)).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = {"A", "AMENITY_TYPE", "amenity_type", "a1_", "Z9"})
	@DisplayName("공통 코드 식별자는 영문자로 시작하는 영문·숫자·밑줄이다")
	void acceptsCommonCodeIdentifiers(String value) {
		assertThat(RequestValueFormat.isCommonCodeIdentifier(value)).isTrue();
	}

	@Test
	@DisplayName("공통 코드 식별자는 50자까지 받고 51자부터 거절한다")
	void limitsCommonCodeIdentifiersToFiftyCharacters() {
		assertThat(RequestValueFormat.isCommonCodeIdentifier("A".repeat(50))).isTrue();
		assertThat(RequestValueFormat.isCommonCodeIdentifier("A".repeat(51))).isFalse();
	}

	@ParameterizedTest(name = "\"{0}\"")
	@NullAndEmptySource
	@ValueSource(strings = {"1ABC", "_A", "A-B", "A B", " A", "A ", "가", "Ａ", "A;x=1", "A.B", "A\n"})
	@DisplayName("숫자·밑줄로 시작하거나 영문·숫자·밑줄 밖 글자가 있으면 공통 코드 식별자가 아니다")
	void rejectsNonCommonCodeIdentifiers(String value) {
		assertThat(RequestValueFormat.isCommonCodeIdentifier(value)).isFalse();
	}

	@Test
	@DisplayName("결제 키는 공백 없는 ASCII(U+0021~U+007E) 1~200자다")
	void checksPaymentKeys() {
		assertThat(RequestValueFormat.isPaymentKey("a")).isTrue();
		assertThat(RequestValueFormat.isPaymentKey("a".repeat(200))).isTrue();
		assertThat(RequestValueFormat.isPaymentKey("tgen_20270101~!@#$%^&*()-_=+[]{};:'\",.<>/?|\\`")).isTrue();
		assertThat(RequestValueFormat.isPaymentKey(null)).isFalse();
		assertThat(RequestValueFormat.isPaymentKey("")).isFalse();
		assertThat(RequestValueFormat.isPaymentKey("a".repeat(201))).isFalse();
		assertThat(RequestValueFormat.isPaymentKey("a b")).isFalse();
		assertThat(RequestValueFormat.isPaymentKey("a\tb")).isFalse();
		assertThat(RequestValueFormat.isPaymentKey("a\u007Fb")).isFalse();
		assertThat(RequestValueFormat.isPaymentKey("a\u0000b")).isFalse();
		assertThat(RequestValueFormat.isPaymentKey("결제키")).isFalse();
		assertThat(RequestValueFormat.isPaymentKey("a b")).isFalse();
	}

	@Test
	@DisplayName("Idempotency-Key는 영문자·숫자·.·_·:·-만 쓴 8~128자다")
	void checksIdempotencyKeys() {
		assertThat(RequestValueFormat.isIdempotencyKey("checkout")).isTrue();
		assertThat(RequestValueFormat.isIdempotencyKey("k".repeat(128))).isTrue();
		assertThat(RequestValueFormat.isIdempotencyKey("Aa0._:-Zz9")).isTrue();
		assertThat(RequestValueFormat.isIdempotencyKey(null)).isFalse();
		assertThat(RequestValueFormat.isIdempotencyKey("")).isFalse();
		assertThat(RequestValueFormat.isIdempotencyKey("abcdefg")).isFalse();
		assertThat(RequestValueFormat.isIdempotencyKey("k".repeat(129))).isFalse();
		assertThat(RequestValueFormat.isIdempotencyKey("checkout/0001")).isFalse();
		assertThat(RequestValueFormat.isIdempotencyKey("checkout 0001")).isFalse();
		assertThat(RequestValueFormat.isIdempotencyKey("checkout+0001")).isFalse();
		assertThat(RequestValueFormat.isIdempotencyKey("checkout,0001")).isFalse();
		assertThat(RequestValueFormat.isIdempotencyKey("checkout\t0001")).isFalse();
		assertThat(RequestValueFormat.isIdempotencyKey("체크아웃-0001")).isFalse();
		assertThat(RequestValueFormat.isIdempotencyKey("ｃｈｅｃｋｏｕｔ")).isFalse();
	}
}
