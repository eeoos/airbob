package kr.kro.airbob.core.domain.accommodation;

import java.util.Objects;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import kr.kro.airbob.core.support.persistence.BaseEntity;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

@Entity
@Getter
@SuperBuilder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OccupancyPolicy extends BaseEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;
	private Integer maxOccupancy;
	private Integer infantOccupancy;
	private Integer petOccupancy;

	public static OccupancyPolicy createOccupancyPolicy(NewOccupancyPolicy occupancyPolicyInfo) {
		return OccupancyPolicy.builder()
			.maxOccupancy(occupancyPolicyInfo.maxOccupancy())
			.infantOccupancy(occupancyPolicyInfo.infantOccupancy())
			.petOccupancy(occupancyPolicyInfo.petOccupancy())
			.build();
	}

	/** 세 값을 모두 바꾸고, 하나라도 바뀌었으면 true */
	public boolean update(NewOccupancyPolicy policy) {
		boolean changed = !Objects.equals(maxOccupancy, policy.maxOccupancy())
			|| !Objects.equals(infantOccupancy, policy.infantOccupancy())
			|| !Objects.equals(petOccupancy, policy.petOccupancy());
		this.maxOccupancy = policy.maxOccupancy();
		this.infantOccupancy = policy.infantOccupancy();
		this.petOccupancy = policy.petOccupancy();
		return changed;
	}
}
