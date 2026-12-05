package kr.kro.airbob.core.support.error;

import org.springframework.boot.logging.LogLevel;
import org.springframework.http.HttpStatus;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum ErrorType {

	// 공통
	INVALID_INPUT_VALUE(HttpStatus.BAD_REQUEST, ErrorCode.C001, "유효하지 않은 입력 값입니다.", LogLevel.INFO),
	METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, ErrorCode.C002, "지원하지 않는 HTTP 메서드입니다.", LogLevel.INFO),
	INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.C003, "서버 내부에서 처리할 수 없는 오류가 발생했습니다.",
		LogLevel.ERROR),
	INVALID_TYPE_VALUE(HttpStatus.BAD_REQUEST, ErrorCode.C004, "유효하지 않은 타입 값입니다.", LogLevel.INFO),
	CURSOR_ENCODING_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.C005, "커서 인코딩 중 오류가 발생했습니다.", LogLevel.ERROR),
	CURSOR_PAGE_SIZE_INVALID(HttpStatus.BAD_REQUEST, ErrorCode.C006, "유효하지 않은 커서 페이지 크기입니다.", LogLevel.INFO),
	INVALID_INPUT(HttpStatus.BAD_REQUEST, ErrorCode.C009, "요청 ID와 리소스가 속한 ID가 일치하지 않습니다.", LogLevel.INFO),
	CURSOR_DECODING_ERROR(HttpStatus.BAD_REQUEST, ErrorCode.C010, "유효하지 않은 커서입니다.", LogLevel.INFO),
	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ErrorCode.C011, "지원하지 않는 요청 Content-Type입니다.",
		LogLevel.INFO),
	RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.R000, "리소스를 찾을 수 없습니다.", LogLevel.INFO),
	SEARCH_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.SE001, "검색 서비스를 일시적으로 사용할 수 없습니다.", LogLevel.WARN),

	// 공통 코드
	COMMON_CODE_GROUP_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.CC001, "존재하지 않는 공통 코드 그룹입니다.", LogLevel.INFO),
	COMMON_CODE_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.CC002, "존재하지 않는 공통 코드입니다.", LogLevel.INFO),
	COMMON_CODE_DUPLICATE(HttpStatus.CONFLICT, ErrorCode.CC003, "이미 존재하는 공통 코드입니다.", LogLevel.INFO),
	COMMON_CODE_GROUP_DUPLICATE(HttpStatus.CONFLICT, ErrorCode.CC004, "이미 존재하는 공통 코드 그룹입니다.", LogLevel.INFO),
	// 인증·회원
	MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.M001, "존재하지 않거나 활성 상태가 아닌 사용자입니다.", LogLevel.INFO),
	EMAIL_DUPLICATION(HttpStatus.CONFLICT, ErrorCode.M002, "이미 존재하는 이메일입니다.", LogLevel.INFO),
	INVALID_PASSWORD(HttpStatus.UNAUTHORIZED, ErrorCode.M003, "비밀번호가 일치하지 않습니다.", LogLevel.INFO),
	UNAUTHORIZED_ACCESS(HttpStatus.UNAUTHORIZED, ErrorCode.M004, "인증이 필요합니다.", LogLevel.INFO),
	HOST_ACCESS_DENIED(HttpStatus.FORBIDDEN, ErrorCode.M005, "숙소에 대한 수정/삭제 권한이 없는 호스트입니다.", LogLevel.INFO),
	ADMIN_ACCESS_DENIED(HttpStatus.FORBIDDEN, ErrorCode.M006, "관리자 권한이 필요합니다.", LogLevel.INFO),
	MEMBER_ROLE_CHANGE_NOT_ALLOWED(HttpStatus.CONFLICT, ErrorCode.M007, "자신의 관리자 권한은 회수할 수 없습니다.", LogLevel.INFO),

	// 숙소
	ACCOMMODATION_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.A001, "존재하지 않거나 삭제된 숙소입니다.", LogLevel.INFO),
	ACCOMMODATION_ACCESS_DENIED(HttpStatus.FORBIDDEN, ErrorCode.A002, "숙소에 대한 접근 권한이 없습니다.", LogLevel.INFO),
	ACCOMMODATION_NOT_PUBLISHED(HttpStatus.BAD_REQUEST, ErrorCode.A003, "게시된 상태의 숙소만 미게시할 수 있습니다.", LogLevel.INFO),
	ACCOMMODATION_INVALID_TYPE(HttpStatus.BAD_REQUEST, ErrorCode.A004, "숙소 유형 코드가 유효하지 않습니다.", LogLevel.INFO),
	ACCOMMODATION_INVALID_PRICE(HttpStatus.BAD_REQUEST, ErrorCode.A005, "숙소 가격이 유효하지 않습니다.", LogLevel.INFO),
	ACCOMMODATION_IMAGE_COUNT_TOO_LOW(HttpStatus.BAD_REQUEST, ErrorCode.A006, "숙소 이미지가 최소 요구 개수 미만입니다.", LogLevel.INFO),
	ACCOMMODATION_INVALID_AMENITY(HttpStatus.BAD_REQUEST, ErrorCode.A007, "편의시설 코드가 유효하지 않습니다.", LogLevel.INFO),
	ACCOMMODATION_LOCATION_RESOLUTION_FAILED(HttpStatus.BAD_REQUEST, ErrorCode.A008, "숙소 위치의 좌표 또는 시간대를 확인할 수 없습니다.",
		LogLevel.INFO),
	PUBLISHING_VALIDATION_FAILED(HttpStatus.BAD_REQUEST, ErrorCode.A009, "숙소 게시를 위한 필수 정보가 누락되거나 유효하지 않습니다.",
		LogLevel.INFO),

	// 예약
	RESERVATION_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.R001, "존재하지 않는 예약입니다.", LogLevel.INFO),
	RESERVATION_CONFLICT(HttpStatus.CONFLICT, ErrorCode.R002, "해당 날짜는 다른 예약과 겹쳐 예약이 불가능합니다.", LogLevel.INFO), // 날짜 중복
	CANNOT_CANCEL_RESERVATION(HttpStatus.CONFLICT, ErrorCode.R004, "결제 완료 상태의 예약만 취소할 수 있습니다.", LogLevel.INFO),
	CANNOT_CONFIRM_RESERVATION(HttpStatus.CONFLICT, ErrorCode.R005, "결제 대기 상태의 예약만 확정할 수 있습니다.", LogLevel.INFO),
	CANNOT_EXPIRE_RESERVATION(HttpStatus.CONFLICT, ErrorCode.R006, "결제 대기 상태의 예약만 만료시킬 수 있습니다.", LogLevel.INFO),
	RESERVATION_STATE_CHANGE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.R007,
		"예약 상태를 변경하는 중 내부 서버 오류가 발생했습니다.",
		LogLevel.ERROR),
	RESERVATION_ACCESS_DENIED(HttpStatus.FORBIDDEN, ErrorCode.R008, "해당 예약에 대한 접근 권한이 없습니다.", LogLevel.INFO),
	INVALID_RESERVATION_DATE(HttpStatus.BAD_REQUEST, ErrorCode.R009, "체크아웃 날짜는 체크인 날짜보다 이후여야 합니다.", LogLevel.INFO),
	RESERVATION_OUTSIDE_BOOKING_WINDOW(HttpStatus.BAD_REQUEST, ErrorCode.R010, "예약 숙박일은 오늘부터 3개월 이내만 선택할 수 있습니다.",
		LogLevel.INFO),
	CANNOT_CONFIRM_EXPIRED_RESERVATION(HttpStatus.CONFLICT, ErrorCode.R011, "결제 유효 시간이 지난 예약은 확정할 수 없습니다.",
		LogLevel.INFO),
	RESERVATION_LOCAL_TIME_INVALID(HttpStatus.BAD_REQUEST, ErrorCode.R012, "해당 날짜에는 숙소의 체크인 또는 체크아웃 시각이 존재하지 않습니다.",
		LogLevel.INFO),
	RESERVATION_OCCUPANCY_EXCEEDED(HttpStatus.BAD_REQUEST, ErrorCode.R013, "예약 인원이 숙소의 최대 수용 인원을 초과했습니다.",
		LogLevel.INFO),
	RESERVATION_CHECK_IN_CLOSED(HttpStatus.CONFLICT, ErrorCode.R014, "숙소 체크인 시각 이후에는 예약할 수 없습니다.", LogLevel.INFO),
	RESERVATION_CANCELLATION_DEADLINE_PASSED(HttpStatus.CONFLICT, ErrorCode.R015, "체크인 시각 이후에는 예약을 취소할 수 없습니다.",
		LogLevel.INFO),
	RESERVATION_CHECKOUT_IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, ErrorCode.R016, "동일한 멱등성 키로 다른 예약 요청을 처리할 수 없습니다.",
		LogLevel.INFO),
	RESERVATION_QUOTE_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.R017, "예약 견적을 찾을 수 없습니다.", LogLevel.INFO),
	RESERVATION_QUOTE_STALE(HttpStatus.CONFLICT, ErrorCode.R019, "예약 조건 또는 금액이 변경되었습니다. 새 견적을 요청해 주세요.", LogLevel.INFO),
	RESERVATION_QUOTE_ALREADY_CHECKED_OUT(HttpStatus.CONFLICT, ErrorCode.R020, "이미 다른 요청으로 사용된 예약 견적입니다.",
		LogLevel.INFO),
	RESERVATION_HOLD_RELEASE_NOT_ALLOWED(HttpStatus.CONFLICT, ErrorCode.R021, "현재 상태에서는 예약 보유를 해제할 수 없습니다.",
		LogLevel.INFO),
	RESERVATION_PAYMENT_ATTEMPT_TOO_LATE(HttpStatus.CONFLICT, ErrorCode.R022, "결제를 시작할 수 있는 시간이 부족합니다.", LogLevel.INFO),
	RESERVATION_PAYMENT_ATTEMPT_NOT_ALLOWED(HttpStatus.CONFLICT, ErrorCode.R023, "현재 예약에는 결제 시도를 발급할 수 없습니다.",
		LogLevel.INFO),
	RESERVATION_PAYMENT_ATTEMPT_INVALID(HttpStatus.CONFLICT, ErrorCode.R024, "유효하지 않은 결제 시도입니다.", LogLevel.INFO),
	RESERVATION_INVENTORY_BUSY(
		HttpStatus.SERVICE_UNAVAILABLE,
		ErrorCode.R025,
		"예약 요청이 몰려 재고를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.",
		LogLevel.WARN),
	RESERVATION_INVENTORY_NOT_READY(
		HttpStatus.SERVICE_UNAVAILABLE,
		ErrorCode.R026,
		"예약 가능한 날짜 정보를 준비하고 있습니다. 잠시 후 다시 시도해 주세요.",
		LogLevel.WARN),

	// 결제
	PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.P001, "존재하지 않는 결제 정보입니다.", LogLevel.INFO),
	TOSS_PAYMENT_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.P002, "Toss Payments 예외", LogLevel.ERROR),
	TOSS_PAYMENT_RESPONSE_PARSING_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.P003, "토스페이먼츠 에러 응답 파싱 실패",
		LogLevel.ERROR),
	PAYMENT_ACCESS_DENIED(HttpStatus.FORBIDDEN, ErrorCode.P004, "해당 결제 정보에 대한 접근 권한이 없습니다.", LogLevel.INFO),
	PAYMENT_OPERATION_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.P005, "존재하지 않는 결제 작업입니다.", LogLevel.INFO),
	PAYMENT_OPERATION_CONFLICT(HttpStatus.CONFLICT, ErrorCode.P006, "기존 결제 작업과 요청 내용이 일치하지 않습니다.", LogLevel.INFO),
	PAYMENT_OPERATION_EXECUTION_FENCE_UNAVAILABLE(
		HttpStatus.SERVICE_UNAVAILABLE,
		ErrorCode.P007,
		"결제 작업을 안전하게 실행할 수 없어 잠시 후 다시 시도해야 합니다.",
		LogLevel.WARN),

	// 위시리스트
	WISHLIST_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.W001, "존재하지 않는 위시리스트입니다.", LogLevel.INFO),
	WISHLIST_ACCESS_DENIED(HttpStatus.FORBIDDEN, ErrorCode.W002, "위시리스트에 대한 접근 권한이 없습니다.", LogLevel.INFO),
	WISHLIST_ACCOMMODATION_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.W003, "존재하지 않는 위시리스트 항목입니다.", LogLevel.INFO),
	WISHLIST_ACCOMMODATION_DUPLICATE(HttpStatus.CONFLICT, ErrorCode.W004, "이미 위시리스트에 추가된 숙소입니다.", LogLevel.INFO),
	WISHLIST_ACCOMMODATION_ACCESS_DENIED(HttpStatus.FORBIDDEN, ErrorCode.W005, "위시리스트 항목에 대한 접근 권한이 없습니다.",
		LogLevel.INFO),

	// 리뷰
	REVIEW_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.V001, "존재하지 않는 리뷰입니다.", LogLevel.INFO),
	REVIEW_SUMMARY_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.V002, "리뷰 요약 정보를 찾을 수 없습니다.", LogLevel.INFO),
	REVIEW_CREATION_DENIED(HttpStatus.FORBIDDEN, ErrorCode.V003, "리뷰를 작성할 권한이 없습니다.", LogLevel.INFO),
	REVIEW_ALREADY_EXISTS(HttpStatus.CONFLICT, ErrorCode.V004, "이미 리뷰를 작성했습니다.", LogLevel.INFO),
	REVIEW_UPDATE_FORBIDDEN(HttpStatus.FORBIDDEN, ErrorCode.V005, "게시된 리뷰만 수정할 수 있습니다.", LogLevel.INFO),
	REVIEW_ACCESS_DENIED(HttpStatus.FORBIDDEN, ErrorCode.V006, "해당 리뷰에 대한 권한이 없습니다.", LogLevel.INFO),

	// 쿠폰
	COUPON_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.CP001, "존재하지 않는 쿠폰입니다.", LogLevel.INFO),
	COUPON_SOLD_OUT(HttpStatus.CONFLICT, ErrorCode.CP002, "쿠폰이 모두 소진되었습니다.", LogLevel.INFO),
	COUPON_ALREADY_ISSUED(HttpStatus.CONFLICT, ErrorCode.CP003, "이미 발급받은 쿠폰입니다.", LogLevel.INFO),
	COUPON_NOT_ISSUABLE(HttpStatus.CONFLICT, ErrorCode.CP005, "발급할 수 없는 쿠폰입니다. (기간 만료 또는 비활성)", LogLevel.INFO),
	MEMBER_COUPON_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.CP006, "보유하지 않은 쿠폰입니다.", LogLevel.INFO),
	COUPON_ALREADY_USED(HttpStatus.CONFLICT, ErrorCode.CP007, "이미 사용한 쿠폰입니다.", LogLevel.INFO),
	COUPON_NOT_APPLICABLE(HttpStatus.CONFLICT, ErrorCode.CP008, "사용할 수 없는 쿠폰입니다. (기간 만료/비활성 또는 최소 결제 금액 미달)",
		LogLevel.INFO),
	COUPON_ALREADY_PREPARED(HttpStatus.CONFLICT, ErrorCode.CP009, "이미 재고가 준비된 쿠폰입니다.", LogLevel.INFO),
	COUPON_STOCK_PREPARATION_NOT_ALLOWED(HttpStatus.CONFLICT, ErrorCode.CP010, "현재 상태에서는 쿠폰 재고를 준비할 수 없습니다.",
		LogLevel.INFO),
	COUPON_STOCK_NOT_PREPARED(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.CP011, "쿠폰 재고가 준비되지 않았습니다.", LogLevel.WARN),
	COUPON_ISSUE_CONTENDED(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.CP012, "발급 요청이 몰리고 있습니다. 잠시 후 다시 시도해 주세요.",
		LogLevel.WARN),
	COUPON_INVALID_CONFIGURATION(HttpStatus.BAD_REQUEST, ErrorCode.CP013, "쿠폰 수량이나 설정이 올바르지 않습니다.", LogLevel.INFO),
	COUPON_CONFIGURATION_LOCKED(HttpStatus.CONFLICT, ErrorCode.CP014, "발급 시작 후에는 쿠폰 수량과 발급 설정을 변경할 수 없습니다.",
		LogLevel.INFO),

	// 이미지
	IMAGE_UPLOAD_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.I001, "이미지 업로드 중 오류가 발생했습니다.", LogLevel.ERROR),
	IMAGE_DELETE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.I002, "이미지 삭제 중 오류가 발생했습니다.", LogLevel.ERROR),
	INVALID_IMAGE_FORMAT(HttpStatus.BAD_REQUEST, ErrorCode.I003, "지원하지 않는 이미지 형식입니다. (JPG, PNG만 가능합니다)", LogLevel.INFO),
	IMAGE_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.I004, "요청한 이미지를 찾을 수 없습니다.", LogLevel.INFO),
	IMAGE_ACCESS_DENIED(HttpStatus.FORBIDDEN, ErrorCode.I005, "해당 이미지에 대한 권한이 없습니다.", LogLevel.INFO),
	EMPTY_IMAGE_FILE(HttpStatus.BAD_REQUEST, ErrorCode.I007, "이미지 파일이 비어 있습니다.", LogLevel.INFO),
	IMAGE_FILE_SIZE_EXCEEDED(HttpStatus.BAD_REQUEST, ErrorCode.I008, "이미지 파일 크기는 10MB를 초과할 수 없습니다.", LogLevel.INFO),
	UPLOAD_SIZE_EXCEEDED(HttpStatus.PAYLOAD_TOO_LARGE, ErrorCode.I009, "파일 또는 요청 전체의 업로드 허용 크기를 초과했습니다.",
		LogLevel.INFO),

	// 정산
	SETTLEMENT_NOT_FOUND(HttpStatus.NOT_FOUND, ErrorCode.S001, "존재하지 않는 정산 내역입니다.", LogLevel.INFO),
	SETTLEMENT_ALREADY_PAID(HttpStatus.CONFLICT, ErrorCode.S002, "이미 지급 완료된 정산입니다.", LogLevel.INFO),
	SETTLEMENT_MONTH_NOT_CLOSED(HttpStatus.CONFLICT, ErrorCode.S003, "아직 마감되지 않은 달의 정산은 지급할 수 없습니다.", LogLevel.INFO),
	SETTLEMENT_ACCESS_DENIED(HttpStatus.FORBIDDEN, ErrorCode.S004, "해당 정산 내역에 대한 접근 권한이 없습니다.", LogLevel.INFO);

	private final HttpStatus status;
	private final ErrorCode code;
	private final String message;
	private final LogLevel logLevel;
}
