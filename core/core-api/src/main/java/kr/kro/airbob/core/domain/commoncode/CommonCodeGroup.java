package kr.kro.airbob.core.domain.commoncode;

import java.util.Locale;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import kr.kro.airbob.core.support.persistence.BaseEntity;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

/**
 * 공통 코드 그룹 정의. PK = 자연키 group_code
 */
@Entity
@Table(name = "common_code_group")
@Getter
@SuperBuilder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CommonCodeGroup extends BaseEntity {

	@Id
	@Column(name = "group_code", length = 50)
	private String groupCode;

	@Column(name = "group_name", nullable = false, length = 100)
	private String groupName;

	@Column(length = 255)
	private String description;

	@Column(name = "is_active", nullable = false)
	private boolean active;

	/**
	 * 저장·조회할 그룹 코드, JVM Locale과 무관한 Locale.ROOT 대문자
	 * 앞뒤 공백은 지우지 않음(입력 검증이 거절하고 경로 값은 없는 그룹)
	 */
	public static String normalizeGroupCode(String groupCode) {
		return groupCode.toUpperCase(Locale.ROOT);
	}

	public void updateDisplay(String groupName, String description, Boolean active) {
		if (groupName != null) {
			this.groupName = groupName;
		}
		if (description != null) {
			this.description = description;
		}
		if (active != null) {
			this.active = active;
		}
	}
}
