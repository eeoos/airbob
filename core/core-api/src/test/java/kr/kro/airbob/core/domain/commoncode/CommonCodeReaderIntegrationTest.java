package kr.kro.airbob.core.domain.commoncode;

import static org.assertj.core.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;

/**
 * 공통 코드 테이블 동작 확인
 * V6 시드의 Flyway 적재, 캐시 적재, 조회·검증
 * enum 제거 뒤 정합성의 단일 소스는 DB, 검증은 CommonCodeReader가 CommonCodeCache로 담당
 */
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@DisplayName("공통 코드 Reader 통합 테스트")
@MockElasticsearchAndS3
class CommonCodeReaderIntegrationTest extends ContainerContextTest {

	@Autowired
	private CommonCodeReader commonCodeReader;

	@Test
	@DisplayName("AMENITY_TYPE: 시드된 활성 코드를 sort_order 순으로 조회한다")
	void readActiveAmenityCodes() {
		List<CommonCodeDetail> codes = commonCodeReader.readActiveCodes(CommonCodeGroups.AMENITY_TYPE);

		assertThat(codes).hasSize(30); // V6 시드 기준(UNKNOWN 제외)
		assertThat(codes.get(0).code()).isEqualTo("WIFI");
		assertThat(codes.get(0).name()).isEqualTo("무선 인터넷");
		assertThat(codes).extracting(CommonCodeDetail::code).contains("KITCHEN", "PARKING", "BALCONY");
	}

	@Test
	@DisplayName("ACCOMMODATION_TYPE: 시드된 활성 코드를 조회한다")
	void readActiveAccommodationCodes() {
		List<CommonCodeDetail> codes = commonCodeReader.readActiveCodes(CommonCodeGroups.ACCOMMODATION_TYPE);

		assertThat(codes).hasSize(16); // V6 시드 기준
		assertThat(codes).extracting(CommonCodeDetail::code)
			.contains("ENTIRE_PLACE", "HOTEL_ROOM", "CASTLE");
	}

	@Test
	@DisplayName("isValidCode: 유효 코드는 통과, 무효/존재하지 않는 코드는 거부한다")
	void validateCode() {
		assertThat(commonCodeReader.isValidCode(CommonCodeGroups.AMENITY_TYPE, "WIFI")).isTrue();
		assertThat(commonCodeReader.isValidCode(CommonCodeGroups.ACCOMMODATION_TYPE, "HOTEL_ROOM")).isTrue();

		assertThat(commonCodeReader.isValidCode(CommonCodeGroups.AMENITY_TYPE, "UNKNOWN")).isFalse();
		assertThat(commonCodeReader.isValidCode(CommonCodeGroups.AMENITY_TYPE, "NOT_EXIST")).isFalse();
		assertThat(commonCodeReader.isValidCode(CommonCodeGroups.AMENITY_TYPE, null)).isFalse();
	}
}
