package kr.kro.airbob.core.api.controller.v1.accommodation.response;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.core.io.ClassPathResource;

import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.HostAccommodationDetailProjection;
import kr.kro.airbob.core.domain.accommodation.OccupancyPolicy;
import tools.jackson.databind.ObjectMapper;

@Tag("context")
@JsonTest
@DisplayName("호스트 편집 정책 JSON 계약")
class PolicyResponseDtoJsonTest {
	@Autowired
	private ObjectMapper objectMapper;

	@Test
	@DisplayName("정책 없음·부분 누락·완전한 정책의 필드와 null을 보존한다")
	void serializesHostPolicyVariants() throws Exception {
		Map<String, PolicyResponseDto.PolicyInfo> policies = Map.of(
			"absent", hostPolicy(null),
			"partial", hostPolicy(OccupancyPolicy.builder().maxOccupancy(4).petOccupancy(2).build()),
			"complete", hostPolicy(OccupancyPolicy.builder()
				.maxOccupancy(4).infantOccupancy(2).petOccupancy(3).build()));

		try (var fixture = new ClassPathResource("contracts/host-policy-contracts.json").getInputStream()) {
			assertThat(objectMapper.readTree(objectMapper.writeValueAsString(policies)))
				.isEqualTo(objectMapper.readTree(fixture));
		}
		assertThat(hostPolicy(OccupancyPolicy.builder().build())).isEqualTo(hostPolicy(null));
	}

	private PolicyResponseDto.PolicyInfo hostPolicy(OccupancyPolicy policy) {
		return AccommodationResponseDto.HostDetail.from(
			new HostAccommodationDetailProjection(
				31L, null, null, null, null, null, null, null, null, AccommodationStatus.DRAFT,
				null, null, null, null, null, null, null,
				policy == null ? null : policy.getMaxOccupancy(),
				policy == null ? null : policy.getInfantOccupancy(),
				policy == null ? null : policy.getPetOccupancy()),
			List.of(), List.of()).policy();
	}
}
