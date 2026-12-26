package kr.kro.airbob.core.api.controller;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.test.context.bean.override.mockito.MockitoBean;

import kr.kro.airbob.core.domain.accommodation.AccommodationCommandService;
import kr.kro.airbob.core.domain.accommodation.AccommodationImageService;
import kr.kro.airbob.core.domain.accommodation.AccommodationQueryService;
import kr.kro.airbob.core.domain.auth.AuthService;
import kr.kro.airbob.core.domain.commoncode.CommonCodeAdminService;
import kr.kro.airbob.core.domain.commoncode.CommonCodeService;
import kr.kro.airbob.core.domain.coupon.CouponIssuanceRebuildService;
import kr.kro.airbob.core.domain.coupon.CouponIssueCancelService;
import kr.kro.airbob.core.domain.coupon.CouponIssueRepublishService;
import kr.kro.airbob.core.domain.coupon.CouponIssueService;
import kr.kro.airbob.core.domain.coupon.CouponIssueStatusService;
import kr.kro.airbob.core.domain.coupon.CouponQueryService;
import kr.kro.airbob.core.domain.coupon.CouponService;
import kr.kro.airbob.core.domain.coupon.CouponStockPreparationService;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponPolicyService;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponQueryService;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionImageService;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionService;
import kr.kro.airbob.core.domain.member.MemberAdminService;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.domain.payment.PaymentCancellationCommandService;
import kr.kro.airbob.core.domain.payment.PaymentOperationCommandService;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewCommandService;
import kr.kro.airbob.core.domain.payment.PaymentOperationManualReviewQueryService;
import kr.kro.airbob.core.domain.payment.PaymentOperationQueryService;
import kr.kro.airbob.core.domain.payment.PaymentQueryService;
import kr.kro.airbob.core.domain.recentlyviewed.RecentlyViewedService;
import kr.kro.airbob.core.domain.reservation.ReservationCheckoutService;
import kr.kro.airbob.core.domain.reservation.ReservationHoldCommandService;
import kr.kro.airbob.core.domain.reservation.ReservationQueryService;
import kr.kro.airbob.core.domain.reservation.ReservationQuoteService;
import kr.kro.airbob.core.domain.review.ReviewImageService;
import kr.kro.airbob.core.domain.review.ReviewService;
import kr.kro.airbob.core.domain.search.AccommodationSearchService;
import kr.kro.airbob.core.domain.wishlist.WishlistService;
import kr.kro.airbob.core.support.monitoring.QueryCountMetricRecorder;

/**
 * 컨트롤러가 부르는 서비스와 쿼리 수 기록기의 목 교체
 * 컨트롤러 문서 테스트가 이 목록 하나로 Spring 컨텍스트 하나를 공유
 * 새 컨트롤러가 새 서비스를 부르면 여기에 추가
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@MockitoBean(types = {
	AccommodationCommandService.class,
	AccommodationImageService.class,
	AccommodationQueryService.class,
	AccommodationSearchService.class,
	AuthService.class,
	CommonCodeAdminService.class,
	CommonCodeService.class,
	CouponIssuanceRebuildService.class,
	CouponIssueCancelService.class,
	CouponIssueRepublishService.class,
	CouponQueryService.class,
	CouponService.class,
	CouponIssueService.class,
	CouponIssueStatusService.class,
	CouponStockPreparationService.class,
	DailyCouponPolicyService.class,
	DailyCouponQueryService.class,
	PromotionImageService.class,
	PromotionService.class,
	MemberAdminService.class,
	MemberService.class,
	PaymentCancellationCommandService.class,
	PaymentOperationCommandService.class,
	PaymentOperationManualReviewCommandService.class,
	PaymentOperationManualReviewQueryService.class,
	PaymentOperationQueryService.class,
	PaymentQueryService.class,
	RecentlyViewedService.class,
	ReservationHoldCommandService.class,
	ReservationQuoteService.class,
	ReservationQueryService.class,
	ReservationCheckoutService.class,
	ReviewImageService.class,
	ReviewService.class,
	WishlistService.class,
	QueryCountMetricRecorder.class
})
public @interface MockedServices{}
