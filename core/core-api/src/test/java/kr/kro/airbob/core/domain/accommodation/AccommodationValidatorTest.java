package kr.kro.airbob.core.domain.accommodation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.time.Clock;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.core.domain.accommodation.port.AccommodationReservationReader;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationImageRepository;
import kr.kro.airbob.core.domain.commoncode.CommonCodeReader;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorField;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("숙소 게시·수정 검증기")
class AccommodationValidatorTest {

	private static final String MISSING = "필수 입력 항목입니다.";
	private static final String ADDRESS_INCOMPLETE = "우편번호·국가·도시·도로명을 모두 입력해야 합니다.";
	private static final String LOCATION_UNRESOLVED = "주소로 위치와 시간대를 확인할 수 없어 주소를 다시 입력해야 합니다.";
	private static final String CHECK_OUT_AFTER_CHECK_IN = "체크인 시간보다 늦을 수 없습니다.";
	private static final String INVALID_AMENITY = "사용할 수 없는 편의시설입니다.";

	@Mock
	private CommonCodeReader commonCodeReader;
	@Mock
	private AccommodationReservationReader reservationReader;
	@Mock
	private AccommodationImageRepository accommodationImageRepository;
	@Mock
	private Clock clock;

	private AccommodationValidator validator;

	@BeforeEach
	void setUp() {
		validator = new AccommodationValidator(commonCodeReader, reservationReader, accommodationImageRepository,
			clock);
	}

	@Test
	@DisplayName("빈 초안의 게시는 빠진 항목을 모두 수정 요청의 JSON 이름으로 이름 순으로 한 번에 담아 400(A009)으로 거절한다")
	void reportsEveryMissingItemOfAnEmptyDraft() {
		Accommodation draft = Accommodation.builder().id(1L).status(AccommodationStatus.DRAFT).build();

		assertPublishingFailure(draft,
			new ErrorField("address_info", ADDRESS_INCOMPLETE),
			new ErrorField("base_price", MISSING),
			new ErrorField("check_in_time", MISSING),
			new ErrorField("check_out_time", MISSING),
			new ErrorField("description", MISSING),
			new ErrorField("name", MISSING),
			new ErrorField("occupancy_policy_info", MISSING),
			new ErrorField("type", MISSING));
		then(accommodationImageRepository).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("이름·설명만 비거나 공백인 초안은 그 두 항목만 담는다")
	void reportsOnlyTheMissingTexts() {
		assertPublishingFailure(publishable(builder -> builder.name(" ").description(null)),
			new ErrorField("description", MISSING),
			new ErrorField("name", MISSING));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incompleteAddresses")
	@DisplayName("주소가 없거나 필수 부분이 빠지면 좌표·시간대를 따로 알리지 않고 address_info 한 항목만 담는다")
	void reportsIncompleteAddressAsOneItem(String label, Address address) {
		assertPublishingFailure(publishable(builder -> builder.address(address).timeZoneId(null)),
			new ErrorField("address_info", ADDRESS_INCOMPLETE));
	}

	static Stream<Arguments> incompleteAddresses() {
		return Stream.of(
			Arguments.of("주소 없음", null),
			Arguments.of("우편번호 없음", seoulAddress().postalCode(null).build()),
			Arguments.of("국가 없음", seoulAddress().country(null).build()),
			Arguments.of("도시 없음", seoulAddress().city(null).build()),
			Arguments.of("도로명 없음", seoulAddress().street(null).build()));
	}

	@ParameterizedTest(name = "[{0}]")
	@ValueSource(strings = {"", "   ", "Mars/Olympus_Mons", "+09:00", "GMT+09:00"})
	@DisplayName("주소는 있는데 시간대가 비었거나 IANA 지역 식별자가 아니면 address_info 한 항목을 담는다")
	void reportsInvalidTimeZoneAsAddress(String timeZoneId) {
		assertPublishingFailure(publishable(builder -> builder.timeZoneId(timeZoneId)),
			new ErrorField("address_info", LOCATION_UNRESOLVED));
	}

	@Test
	@DisplayName("주소는 있는데 시간대나 좌표가 없으면 address_info 한 항목을 담는다")
	void reportsMissingLocationAsAddress() {
		assertPublishingFailure(publishable(builder -> builder.timeZoneId(null)),
			new ErrorField("address_info", LOCATION_UNRESOLVED));
		assertPublishingFailure(publishable(builder -> builder.address(seoulAddress().latitude(null).build())),
			new ErrorField("address_info", LOCATION_UNRESOLVED));
	}

	@Test
	@DisplayName("체크인·체크아웃 시간은 빠진 쪽을 따로 담는다")
	void reportsMissingTurnoverTimesSeparately() {
		assertPublishingFailure(publishable(builder -> builder.checkInTime(null)),
			new ErrorField("check_in_time", MISSING));
		assertPublishingFailure(publishable(builder -> builder.checkOutTime(null)),
			new ErrorField("check_out_time", MISSING));
	}

	@Test
	@DisplayName("체크아웃 시간이 체크인 시간보다 늦으면 check_out_time 항목과 시간 순서 사유를 담는다")
	void reportsCheckOutAfterCheckIn() {
		assertPublishingFailure(
			publishable(builder -> builder.checkInTime(LocalTime.of(10, 0)).checkOutTime(LocalTime.of(12, 0))),
			new ErrorField("check_out_time", CHECK_OUT_AFTER_CHECK_IN));
	}

	@Test
	@DisplayName("1원 미만 기본 요금과 빠진 유형·인원 정책은 각각 담는다")
	void reportsPriceTypeAndPolicy() {
		assertPublishingFailure(publishable(builder -> builder.basePrice(0L).type(null)
			.occupancyPolicy(OccupancyPolicy.builder().maxOccupancy(4).infantOccupancy(null).petOccupancy(0).build())),
			new ErrorField("base_price", "1 이상이어야 합니다."),
			new ErrorField("occupancy_policy_info", MISSING),
			new ErrorField("type", MISSING));
	}

	@Test
	@DisplayName("빠진 정보가 없을 때만 이미지 수를 보고 이미지가 없으면 400(A006)으로 거절한다")
	void checksImagesOnlyWithoutMissingItems() {
		Accommodation accommodation = publishable(UnaryOperator.identity());
		given(accommodationImageRepository.countByAccommodationId(1L)).willReturn(0L);

		assertThatThrownBy(() -> validator.validateForPublishing(accommodation))
			.isInstanceOfSatisfying(CoreException.class, exception -> {
				assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_IMAGE_COUNT_TOO_LOW);
				assertThat(exception.getData()).isNull();
			});
	}

	@Test
	@DisplayName("필요한 정보와 이미지가 모두 있으면 게시 검증을 통과한다")
	void passesCompleteAccommodation() {
		given(accommodationImageRepository.countByAccommodationId(1L)).willReturn(1L);

		assertThatCode(() -> validator.validateForPublishing(publishable(UnaryOperator.identity())))
			.doesNotThrowAnyException();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("reversedTimes")
	@DisplayName("숙소 수정에서 체크아웃 시간이 체크인 시간보다 늦으면 400(A012)이고, field는 체크아웃을 보냈으면 check_out_time, 체크인만 보냈으면 check_in_time이다")
	void reportsReversedTimesOfUpdate(String label, LocalTime checkIn, LocalTime checkOut, ErrorField expected) {
		Accommodation accommodation = publishable(UnaryOperator.identity());
		AccommodationPatch patch = new AccommodationPatch(null, null, null, null, null, checkIn, checkOut);

		assertThatThrownBy(() -> validator.validateTurnoverTimes(accommodation, patch))
			.isInstanceOfSatisfying(CoreException.class, exception -> {
				assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_CHECK_OUT_AFTER_CHECK_IN);
				assertThat(exception.getData()).isEqualTo(List.of(expected));
			});
	}

	static Stream<Arguments> reversedTimes() {
		ErrorField checkOut = new ErrorField("check_out_time", CHECK_OUT_AFTER_CHECK_IN);
		return Stream.of(
			Arguments.of("둘 다 보냄", LocalTime.of(11, 0), LocalTime.of(15, 0), checkOut),
			Arguments.of("체크아웃만 보냄", null, LocalTime.of(16, 0), checkOut),
			Arguments.of("체크인만 보냄", LocalTime.of(10, 0), null,
				new ErrorField("check_in_time", "체크아웃 시간보다 이를 수 없습니다.")));
	}

	@Test
	@DisplayName("숙소 수정의 편의시설 코드를 대문자로 맞추고, 쓸 수 없는 코드는 그 위치 모두를 400(A007)에 담는다")
	void reportsEveryInvalidAmenityPosition() {
		given(commonCodeReader.isValidCode(eq("AMENITY_TYPE"), anyString()))
			.willAnswer(invocation -> "WIFI".equals(invocation.getArgument(1)));
		List<NewAmenity> amenities = List.of(new NewAmenity("no_such", 1), new NewAmenity("wifi", 2),
			new NewAmenity("RETIRED", 1));

		assertThatThrownBy(() -> validator.normalizeAmenities(amenities))
			.isInstanceOfSatisfying(CoreException.class, exception -> {
				assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_INVALID_AMENITY);
				assertThat(exception.getData()).isEqualTo(List.of(
					new ErrorField("amenity_infos[0].name", INVALID_AMENITY),
					new ErrorField("amenity_infos[2].name", INVALID_AMENITY)));
			});
		assertThat(validator.normalizeAmenities(List.of(new NewAmenity("wifi", 2))))
			.containsExactly(Map.entry("WIFI", 2));
	}

	@Test
	@DisplayName("쓸 수 없는 편의시설 위치는 다른 입력 오류 목록처럼 field 오름차순으로 담는다")
	void sortsInvalidAmenityPositionsByField() {
		given(commonCodeReader.isValidCode(eq("AMENITY_TYPE"), anyString()))
			.willAnswer(invocation -> !invocation.<String>getArgument(1).startsWith("NO_SUCH"));
		List<NewAmenity> amenities = IntStream.range(0, 11)
			.mapToObj(index -> new NewAmenity((index == 2 || index == 10 ? "no_such_" : "code_") + index, 1))
			.toList();

		assertThatThrownBy(() -> validator.normalizeAmenities(amenities))
			.isInstanceOfSatisfying(CoreException.class, exception -> {
				assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_INVALID_AMENITY);
				assertThat(exception.getData()).isEqualTo(List.of(
					new ErrorField("amenity_infos[10].name", INVALID_AMENITY),
					new ErrorField("amenity_infos[2].name", INVALID_AMENITY)));
			});
	}

	private void assertPublishingFailure(Accommodation accommodation, ErrorField... fields) {
		assertThatThrownBy(() -> validator.validateForPublishing(accommodation))
			.isInstanceOfSatisfying(CoreException.class, exception -> {
				assertThat(exception.getErrorType()).isEqualTo(ErrorType.PUBLISHING_VALIDATION_FAILED);
				assertThat(exception.getData()).isEqualTo(List.of(fields));
			});
	}

	private static Accommodation publishable(UnaryOperator<Accommodation.AccommodationBuilder<?, ?>> change) {
		return change.apply(Accommodation.builder()
			.id(1L)
			.name("게시 가능한 숙소")
			.description("설명")
			.basePrice(100_000L)
			.currency("KRW")
			.type("ENTIRE_HOME")
			.timeZoneId("Asia/Seoul")
			.address(seoulAddress().build())
			.occupancyPolicy(OccupancyPolicy.builder().maxOccupancy(4).infantOccupancy(1).petOccupancy(0).build())
			.checkInTime(LocalTime.of(15, 0))
			.checkOutTime(LocalTime.of(11, 0))
			.status(AccommodationStatus.DRAFT)).build();
	}

	private static Address.AddressBuilder<?, ?> seoulAddress() {
		return Address.builder()
			.country("KR")
			.city("Seoul")
			.street("Sejong-daero")
			.postalCode("04524")
			.latitude(37.5665)
			.longitude(126.9780);
	}
}
