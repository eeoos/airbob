package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.repository.PromotionRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/** 이벤트의 조회 구현 컴포넌트 */
@Component
@RequiredArgsConstructor
public class PromotionReader {

	private final PromotionRepository promotionRepository;

	public Promotion read(Long promotionId) {
		return promotionRepository.findById(promotionId)
			.orElseThrow(() -> new CoreException(ErrorType.PROMOTION_NOT_FOUND));
	}

	/** 회원에게 보이는 켜진 이벤트, 꺼졌으면 없는 이벤트와 같은 오류 */
	public Promotion readActive(Long promotionId) {
		return promotionRepository.findById(promotionId).filter(Promotion::isActive)
			.orElseThrow(() -> new CoreException(ErrorType.PROMOTION_NOT_FOUND));
	}

	/** 수정용으로 이벤트 행을 FOR UPDATE로 잠금 */
	public Promotion readForUpdate(Long promotionId) {
		return promotionRepository.findByIdForUpdate(promotionId)
			.orElseThrow(() -> new CoreException(ErrorType.PROMOTION_NOT_FOUND));
	}

	/** 회차를 바꾸는 동안 이벤트가 켜지거나 꺼지지 않게 회차의 이벤트 행을 FOR SHARE로 잠금 */
	public Promotion readByCouponForShare(Long couponId) {
		return promotionRepository.findByCouponIdForShare(couponId)
			.orElseThrow(() -> new CoreException(ErrorType.COUPON_NOT_FOUND));
	}

	/** 켜져 있고 그날이 기간 안인 이벤트의 ID, 만든 순서 */
	public List<Long> readActiveIdsOpenOn(LocalDate date) {
		return promotionRepository.findActiveIdsOpenOn(date);
	}

	/** 켜져 있고 종료일이 그날이거나 그 뒤인 이벤트, 노출 순서대로이고 순서가 같으면 나중에 만든 이벤트가 먼저 */
	public List<Promotion> readActiveNotEndedOn(LocalDate date) {
		return promotionRepository.findAllActiveNotEndedOn(date);
	}

	/** 꺼졌거나 끝난 이벤트까지 노출 순서대로, 순서가 같으면 나중에 만든 이벤트가 먼저 */
	public List<Promotion> readAll() {
		return promotionRepository.findAllByOrderByDisplayOrderAscIdDesc();
	}

	/**
	 * 맨 뒤에 놓일 노출 순서, 이벤트가 없으면 1
	 * 가장 큰 값이 int의 끝이면 음수가 되고, 이벤트의 설정 검사가 거절
	 */
	public int readNextDisplayOrder() {
		return promotionRepository.findMaxDisplayOrder().orElse(0) + 1;
	}
}
