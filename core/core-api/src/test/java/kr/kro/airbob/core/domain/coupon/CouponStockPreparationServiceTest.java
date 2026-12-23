package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.*;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import kr.kro.airbob.core.domain.coupon.repository.CouponIssueQuarantineRepository;
import kr.kro.airbob.core.domain.coupon.repository.CouponIssueUnitStore;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

class CouponStockPreparationServiceTest {
	@Test
	void rejectsInactiveAndPreviouslyIssuedCampaigns() {
		var coupons = mock(CouponRepository.class);
		var members = mock(MemberCouponRepository.class);
		var units = mock(CouponIssueUnitStore.class);
		var service = new CouponStockPreparationService(
			new CouponReader(coupons, members, units, mock(CouponIssueQuarantineRepository.class)),
			new CouponWriter(coupons, units));
		var now = LocalDateTime.of(2026, 10, 9, 10, 0);
		given(units.databaseNow()).willReturn(now);
		given(coupons.findByIdForUpdate(1L)).willReturn(Optional.of(coupon(false, now)));
		assertThatThrownBy(() -> service.prepare(1L)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType())
				.isEqualTo(ErrorType.COUPON_STOCK_PREPARATION_NOT_ALLOWED));
		given(coupons.findByIdForUpdate(1L)).willReturn(Optional.of(coupon(true, now)));
		given(members.countByCouponId(1L)).willReturn(1L);
		assertThatThrownBy(() -> service.prepare(1L)).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType())
				.isEqualTo(ErrorType.COUPON_STOCK_PREPARATION_NOT_ALLOWED));
		then(units).should(never()).insertRange(anyLong(), anyInt(), anyInt());
	}

	private Coupon coupon(boolean active, LocalDateTime now) {
		return Coupon.builder().id(1L).name("coupon").totalQuantity(10)
			.isActive(active).issueStartAt(now.plusHours(1)).issueEndAt(now.plusHours(2)).build();
	}
}
