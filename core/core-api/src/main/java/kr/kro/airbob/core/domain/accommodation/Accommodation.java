package kr.kro.airbob.core.domain.accommodation;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import kr.kro.airbob.core.domain.member.Member;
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
public class Accommodation extends BaseEntity {

	private static final String DEFAULT_CURRENCY = "KRW";

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@JdbcTypeCode(SqlTypes.BINARY)
	@Column(nullable = false, unique = true, updatable = false, columnDefinition = "BINARY(16)")
	private UUID accommodationUid;
	private String name;

	private String description;

	private Long basePrice;

	@Column(length = 3)
	private String currency;

	private String thumbnailUrl;

	// 공통 코드(ACCOMMODATION_TYPE)의 code 값
	// FK 없이 보관, 검증은 애플리케이션 레벨(CommonCodeReader)
	private String type;

	@OneToOne(fetch = FetchType.LAZY, orphanRemoval = true, cascade = CascadeType.ALL)
	private Address address;

	@Column(length = 64)
	private String timeZoneId;

	@OneToOne(fetch = FetchType.LAZY, orphanRemoval = true, cascade = CascadeType.ALL)
	private OccupancyPolicy occupancyPolicy;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "member_id", nullable = false)
	private Member member;

	@Column(nullable = false)
	private LocalTime checkInTime;

	@Column(nullable = false)
	private LocalTime checkOutTime;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private AccommodationStatus status;

	@PrePersist
	protected void onCreate() {
		if (this.accommodationUid == null) {
			this.accommodationUid = UUID.randomUUID();
		}
		if (this.status == null) {
			this.status = AccommodationStatus.DRAFT; // 생성 시 기본 상태 DRAFT
		}
	}

	/** 체크인 15:00, 체크아웃 11:00, 통화 KRW로 채운 빈 초안 */
	public static Accommodation createAccommodation(Member member) {
		return Accommodation.builder()
			.checkInTime(LocalTime.of(15, 0))
			.checkOutTime(LocalTime.of(11, 0))
			.currency(DEFAULT_CURRENCY)
			.member(member)
			.build();
	}

	/**
	 * 보낸 기본 정보(이름·설명·요금·통화·유형)로 변경, null 항목은 유지
	 * 체크인·체크아웃 시간은 updateTurnoverTimes가 맡음
	 * 값이 하나라도 바뀌었으면 true
	 */
	public boolean updateAccommodation(AccommodationPatch patch) {
		// 국제화 전이라 통화는 KRW만 받음(요청 검증), 보낸 값 대신 KRW 저장
		String nextCurrency = patch.currency() == null ? null : DEFAULT_CURRENCY;
		// 유효성은 서비스 계층(AccommodationValidator.validateType)에서 사전 검증
		String nextType = patch.type() == null ? null : patch.type().toUpperCase(Locale.ROOT);
		boolean changed = isNewValue(name, patch.name())
			|| isNewValue(description, patch.description())
			|| isNewValue(basePrice, patch.basePrice())
			|| isNewValue(currency, nextCurrency)
			|| isNewValue(type, nextType);

		if (patch.name() != null) {
			this.name = patch.name();
		}

		if (patch.description() != null) {
			this.description = patch.description();
		}

		if (patch.basePrice() != null) {
			this.basePrice = patch.basePrice();
		}

		if (nextCurrency != null) {
			this.currency = nextCurrency;
		}

		if (nextType != null) {
			this.type = nextType;
		}
		return changed;
	}

	/**
	 * 보낸 체크인·체크아웃 시간으로 변경, null이면 유지
	 * 하나라도 바뀌었으면 true
	 */
	public boolean updateTurnoverTimes(LocalTime nextCheckInTime, LocalTime nextCheckOutTime) {
		boolean changed = isNewValue(checkInTime, nextCheckInTime) || isNewValue(checkOutTime, nextCheckOutTime);
		if (nextCheckInTime != null) {
			this.checkInTime = nextCheckInTime;
		}
		if (nextCheckOutTime != null) {
			this.checkOutTime = nextCheckOutTime;
		}
		return changed;
	}

	// 보낸 값(null이면 유지)이 지금 값과 다른지
	private static boolean isNewValue(Object current, Object next) {
		return next != null && !next.equals(current);
	}

	public void updateLocation(Address address, ZoneId timeZone) {
		this.address = Objects.requireNonNull(address);
		this.timeZoneId = Objects.requireNonNull(timeZone).getId();
	}

	public void updateOccupancyPolicy(OccupancyPolicy occupancyPolicy) {
		this.occupancyPolicy = occupancyPolicy;
	}

	public void publish() {
		this.status = AccommodationStatus.PUBLISHED;
	}

	public void unpublish() {
		this.status = AccommodationStatus.UNPUBLISHED;
	}

	public void delete() {
		this.status = AccommodationStatus.DELETED;
	}

	public void updateThumbnailUrl(String imageUrl) {
		this.thumbnailUrl = imageUrl;
	}

	public String bookingCurrency() {
		return currency == null || currency.isBlank() ? DEFAULT_CURRENCY : currency;
	}

	public boolean isOwnedBy(Long memberId) {
		return member != null && Objects.equals(member.getId(), memberId);
	}
}
