package kr.kro.airbob.core.support.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.MutablePropertyValues;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.format.support.DefaultFormattingConversionService;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.DataBinder;
import org.springframework.validation.FieldError;
import org.springframework.validation.MapBindingResult;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;

import jakarta.validation.Valid;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Negative;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.support.validation.NotBlankWhenPresent;

@DisplayName("입력 검증 필드 오류 변환")
class ErrorFieldTest {

	private static final String REJECTED_SECRET = "secret-validation-value";

	private static final ValidatorFactory VALIDATOR_FACTORY = Validation.buildDefaultValidatorFactory();
	private static final SpringValidatorAdapter VALIDATOR = new SpringValidatorAdapter(
		VALIDATOR_FACTORY.getValidator());

	@AfterAll
	static void closeValidatorFactory() {
		VALIDATOR_FACTORY.close();
	}

	@Test
	@DisplayName("본문 필드는 경로 조각마다 snake_case JSON 이름으로 바꾸고 이름 오름차순으로 담는다")
	void writesJsonNamesOfNestedAndListFieldsInOrder() {
		Body body = new Body(new AddressInfo(null), Arrays.asList(new AmenityInfo(null), null), "");

		List<ErrorField> errors = ErrorField.fromJsonBody(validate(body));

		assertThat(errors).containsExactly(
			new ErrorField("address_info.postal_code", "필수 입력 항목입니다."),
			new ErrorField("amenity_infos[0].count", "필수 입력 항목입니다."),
			new ErrorField("amenity_infos[1]", "필수 입력 항목입니다."),
			new ErrorField("display_name", "공백일 수 없습니다."));
	}

	@Test
	@DisplayName("쿼리 바인딩 필드는 이름을 바꾸지 않는다")
	void keepsParameterNamesAsGiven() {
		List<ErrorField> errors = ErrorField.fromParameters(validate(new Query(-1, null)));

		assertThat(errors).containsExactly(new ErrorField("minPrice", "0 이상이어야 합니다."));
	}

	@ParameterizedTest(name = "[{0}] → {1}")
	@MethodSource("nicknames")
	@DisplayName("한 필드가 여러 제약을 어기면 누락 → 공백 → 길이 → 형식 순서의 첫 위반 하나만 담는다")
	void picksTheFirstViolationOfAField(String nickname, String reason) {
		List<ErrorField> errors = ErrorField.fromJsonBody(validate(new Signup(nickname, "a@b.kr")));

		assertThat(errors).containsExactly(new ErrorField("nickname", reason));
	}

	static Stream<Arguments> nicknames() {
		return Stream.of(
			Arguments.of(null, "필수 입력 항목입니다."),
			Arguments.of("", "공백일 수 없습니다."),
			Arguments.of(" ".repeat(21), "공백일 수 없습니다."),
			Arguments.of("a".repeat(21), "1자 이상 20자 이하여야 합니다."),
			Arguments.of("a".repeat(21) + "!", "1자 이상 20자 이하여야 합니다."),
			Arguments.of("a!", "영문자와 숫자만 쓸 수 있습니다."));
	}

	@Test
	@DisplayName("길이 위반과 이메일 형식 위반이 함께면 길이 사유를 담는다")
	void prefersLengthOverFormat() {
		List<ErrorField> errors = ErrorField.fromJsonBody(validate(new Signup("traveler", "a".repeat(10))));

		assertThat(errors).containsExactly(new ErrorField("email", "8자 이하여야 합니다."));
	}

	@ParameterizedTest(name = "{0} → {1}")
	@MethodSource("ratings")
	@DisplayName("범위 제약은 제약 속성의 경계를 사유에 담고, 같은 단계의 위반이 여럿이면 명시한 경계를 먼저 고른다")
	void writesBoundsOfRangeConstraints(int rating, String reason) {
		List<ErrorField> errors = ErrorField.fromJsonBody(validate(new Review(rating)));

		assertThat(errors).containsExactly(new ErrorField("rating", reason));
	}

	static Stream<Arguments> ratings() {
		return Stream.of(Arguments.of(0, "1 이상이어야 합니다."), Arguments.of(6, "5 이하여야 합니다."));
	}

	@Test
	@DisplayName("제약 종류마다 정한 한국어 문구를 쓰고 목록 크기는 개, 문자열 길이는 자로 적는다")
	void writesFixedKoreanReasonsPerConstraint() {
		Constraints constraints = new Constraints("a".repeat(256), List.of("a", "b", "c"), 0, -1, "not-an-email",
			"   ", -1);

		List<ErrorField> errors = ErrorField.fromJsonBody(validate(constraints));

		assertThat(errors).containsExactly(
			new ErrorField("description", "255자 이하여야 합니다."),
			new ErrorField("email", "이메일 형식이 아닙니다."),
			new ErrorField("image_urls", "1개 이상 2개 이하여야 합니다."),
			new ErrorField("min_count", "0 이상이어야 합니다."),
			new ErrorField("name", "공백일 수 없습니다."),
			new ErrorField("positive_count", "0보다 커야 합니다."),
			new ErrorField("zero_or_more", "0 이상이어야 합니다."));
	}

	@Test
	@DisplayName("규칙을 문구로 만들 수 없는 Pattern·AssertTrue만 DTO 문구를 쓰고, 문구가 없거나 값을 끼워 넣으면 일반 문구로 답한다")
	void usesDtoMessagesOnlyForPatternAndAssertTrue() {
		List<ErrorField> errors = ErrorField.fromJsonBody(validate(new Rules("x", "x", "x")));

		assertThat(errors).containsExactly(
			new ErrorField("echoing_code", "유효하지 않은 값입니다."),
			new ErrorField("plain_code", "유효하지 않은 값입니다."),
			new ErrorField("range_valid", "시작은 끝보다 앞서야 합니다."),
			new ErrorField("worded_code", "영문 대문자만 쓸 수 있습니다."));
	}

	@Test
	@DisplayName("사유 문구를 정하지 않은 제약은 일반 문구로 답한다")
	void answersGenericReasonForUnknownConstraints() {
		assertThat(ErrorField.fromJsonBody(validate(new Unknown(1))))
			.containsExactly(new ErrorField("balance", "유효하지 않은 값입니다."));
	}

	@Test
	@DisplayName("요청 언어와 서버 로케일이 영어여도 사유는 한국어다")
	void writesKoreanReasonsRegardlessOfLocale() {
		Locale previousDefault = Locale.getDefault();
		Locale previousRequest = LocaleContextHolder.getLocale();
		try {
			Locale.setDefault(Locale.US);
			LocaleContextHolder.setLocale(Locale.US);

			List<ErrorField> errors = ErrorField.fromJsonBody(validate(new Signup(" ", "a@b.kr")));

			assertThat(errors).containsExactly(new ErrorField("nickname", "공백일 수 없습니다."));
		} finally {
			Locale.setDefault(previousDefault);
			LocaleContextHolder.setLocale(previousRequest);
		}
	}

	@Test
	@DisplayName("바인딩에 실패한 쿼리 필드는 거절 값 없이 기대한 형을 사유로 쓴다")
	void writesTheExpectedTypeOfBindingFailures() {
		DataBinder binder = new DataBinder(new TypedQuery(), "query");
		binder.setConversionService(new DefaultFormattingConversionService());
		binder.bind(new MutablePropertyValues(Map.of("count", "1.5", "ratio", "abc", "date", "2027-02-30",
			"id", "not-a-uuid", "sort", "OLDEST", "active", "maybe")));

		List<ErrorField> errors = ErrorField.fromParameters(binder.getBindingResult().getFieldErrors());

		assertThat(errors).containsExactly(
			new ErrorField("active", "true 또는 false여야 합니다."),
			new ErrorField("count", "정수여야 합니다."),
			new ErrorField("date", "날짜(YYYY-MM-DD)여야 합니다."),
			new ErrorField("id", "UUID 형식이어야 합니다."),
			new ErrorField("ratio", "숫자여야 합니다."),
			new ErrorField("sort", "다음 중 하나여야 합니다: LATEST, RATING_DESC"));
		assertThat(errors).extracting(ErrorField::reason).noneMatch(reason -> reason.contains("1.5")
			|| reason.contains("abc") || reason.contains("not-a-uuid") || reason.contains("OLDEST"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"password", "paymentKey", "evidenceReference", "displayName"})
	@DisplayName("제약 위반 정보가 없는 필드 오류는 거절 값이 든 기본 문구 대신 일반 사유로 답한다")
	void ignoresDefaultMessagesOfFieldErrorsWithoutViolation(String field) {
		MapBindingResult bindingResult = new MapBindingResult(Map.of(field, REJECTED_SECRET), "request");
		bindingResult.rejectValue(field, "Pattern", "must not be " + REJECTED_SECRET);

		List<ErrorField> errors = ErrorField.fromJsonBody(bindingResult.getFieldErrors());

		assertThat(errors).singleElement().satisfies(error -> {
			assertThat(error.reason()).isEqualTo("유효하지 않은 값입니다.");
			assertThat(error.reason()).doesNotContain(REJECTED_SECRET).doesNotContain("must not be");
		});
	}

	@Test
	@DisplayName("원인 예외 없이 만든 바인딩 실패는 거절 값과 변환 문구 대신 일반 사유로 답한다")
	void ignoresDefaultMessagesOfBindingFailuresWithoutCause() {
		FieldError bindingFailure = new FieldError("request", "minPrice", REJECTED_SECRET, true,
			new String[] {"typeMismatch.request.minPrice", "typeMismatch"}, null,
			"Failed to convert property value of type 'java.lang.String' to required type 'java.lang.Integer'"
				+ " for property 'minPrice'; For input string: \"" + REJECTED_SECRET + "\"");

		List<ErrorField> errors = ErrorField.fromParameters(List.of(bindingFailure));

		assertThat(errors).containsExactly(new ErrorField("minPrice", "유효하지 않은 값입니다."));
		assertThat(errors.getFirst().reason()).doesNotContain(REJECTED_SECRET).doesNotContain("typeMismatch")
			.doesNotContain("Integer");
	}

	@Test
	@DisplayName("매개변수 오류는 이름과 누락·형·허용 범위 사유로 만든다")
	void writesParameterErrors() {
		assertThat(ErrorField.ofMissing("Idempotency-Key"))
			.isEqualTo(new ErrorField("Idempotency-Key", "필수 입력 항목입니다."));
		assertThat(ErrorField.ofTypeMismatch("accommodationId", Long.class))
			.isEqualTo(new ErrorField("accommodationId", "정수여야 합니다."));
		assertThat(ErrorField.ofTypeMismatch("id", long.class)).isEqualTo(new ErrorField("id", "정수여야 합니다."));
		assertThat(ErrorField.ofOutOfRange("size", 1, 50)).isEqualTo(new ErrorField("size", "1 이상 50 이하여야 합니다."));
		assertThat(ErrorField.ofNotIntegerBetween("size", 1, 50))
			.isEqualTo(new ErrorField("size", "1 이상 50 이하의 정수여야 합니다."));
		assertThat(ErrorField.ofAtLeast("base_price", 1)).isEqualTo(new ErrorField("base_price", "1 이상이어야 합니다."));
	}

	@Test
	@DisplayName("로그용 표기는 등록되지 않은 매개변수·파트의 보낸 이름을 표식으로 바꾸고 등록된 이름은 그대로 둔다")
	void hidesUnregisteredParameterNamesInLogs() {
		String log = ErrorField.toLogText(List.of(ErrorField.ofUnknownParameter("x2\nFORGED-LINE"),
			ErrorField.ofUnknownPart("part\nFORGED-PART"), ErrorField.ofRepeatedParameter("size"),
			ErrorField.ofNotFile("images")));

		assertThat(log).doesNotContain("FORGED-LINE").doesNotContain("FORGED-PART").doesNotContain("\n")
			.contains("(unregistered)").contains("field=size").contains("field=images");
		assertThat(ErrorField.toLogText("plain")).isEqualTo("plain");
	}

	private static List<FieldError> validate(Object target) {
		BeanPropertyBindingResult result = new BeanPropertyBindingResult(target, "request");
		VALIDATOR.validate(target, result);
		return result.getFieldErrors();
	}

	private record Body(
		@Valid AddressInfo addressInfo,
		List<@NotNull @Valid AmenityInfo> amenityInfos,
		@NotBlankWhenPresent @Size(min = 1, max = 20) String displayName) {
	}

	private record AddressInfo(@NotBlank String postalCode) {
	}

	private record AmenityInfo(@NotNull Integer count) {
	}

	private record Query(@Min(0) Integer minPrice, String destination) {
	}

	private record Signup(
		@NotBlank @Size(min = 1, max = 20) @Pattern(regexp = "[A-Za-z0-9]*", message = "영문자와 숫자만 쓸 수 있습니다.") String nickname,
		@NotBlank @Email @Size(max = 8) String email) {
	}

	private record Review(@NotNull @Positive @Min(1) @Max(5) Integer rating) {
	}

	private record Constraints(
		@Size(max = 255) String description,
		@Size(min = 1, max = 2) List<String> imageUrls,
		@Positive Integer positiveCount,
		@Min(0) Integer minCount,
		@Email String email,
		@NotBlankWhenPresent String name,
		@PositiveOrZero Integer zeroOrMore) {
	}

	private record Rules(
		@Pattern(regexp = "[A-Z]+", message = "영문 대문자만 쓸 수 있습니다.") String wordedCode,
		@Pattern(regexp = "[A-Z]+") String plainCode,
		@Pattern(regexp = "[A-Z]+", message = "${validatedValue}은 쓸 수 없습니다.") String echoingCode) {

		@AssertTrue(message = "시작은 끝보다 앞서야 합니다.")
		public boolean isRangeValid() {
			return false;
		}
	}

	private record Unknown(@Negative Integer balance) {
	}

	private enum Sort {
		LATEST,
		RATING_DESC
	}

	static final class TypedQuery {
		private Integer count;
		private Double ratio;
		private LocalDate date;
		private UUID id;
		private Sort sort;
		private Boolean active;

		public void setCount(Integer count) {
			this.count = count;
		}

		public void setRatio(Double ratio) {
			this.ratio = ratio;
		}

		public void setDate(LocalDate date) {
			this.date = date;
		}

		public void setId(UUID id) {
			this.id = id;
		}

		public void setSort(Sort sort) {
			this.sort = sort;
		}

		public void setActive(Boolean active) {
			this.active = active;
		}
	}
}
